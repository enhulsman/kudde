//! The pairing code a desk shows as a QR code (openspec/changes/qr-pairing,
//! design D1): `KUDDE1;u=<user>;p=<port>;k=SHA256:<fp>,...;a=<addr>,...`.
//! Parsed here once, for every platform.

use std::sync::{Arc, Mutex};

use russh::client;
use russh::keys::PublicKeyOrCertificate;
use russh::keys::ssh_key::HashAlg;
use tokio::time::{Duration, Instant};

use crate::machines::{host_ok, user_ok};
use crate::password_setup::{SetupCancel, runtime};
use crate::ssh::{ReachKind, SshError, connect_error, host_key_type};

/// What a valid version 1 code carries.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct PairingCode {
    pub user: String,
    pub port: u16,
    /// One to eight `SHA256:` host key fingerprints, in the code's order.
    pub fingerprints: Vec<String>,
    /// Up to five addresses, in the machine's order of preference.
    pub addresses: Vec<String>,
}

/// Why a text is not a code this app can use.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Error)]
pub enum PairingError {
    /// "This is not a code from the kudde setup line."
    NotKudde,
    /// "This code is from a newer kudde. Update kudde on this phone."
    Newer,
}

impl std::fmt::Display for PairingError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(match self {
            PairingError::NotKudde => "not a kudde pairing code",
            PairingError::Newer => "a pairing code from a newer kudde",
        })
    }
}

impl std::error::Error for PairingError {}

/// Reads a scanned text.
#[uniffi::export]
pub fn parse_pairing_code(text: &str) -> Result<PairingCode, PairingError> {
    use PairingError::{Newer, NotKudde};
    // Rejected whole: cutting could turn one address into another.
    if text.len() > MAX_LEN || !text.is_ascii() {
        return Err(NotKudde);
    }
    let mut segments = text.split(';');
    let version = segments.next().unwrap_or("");
    let digits = version.strip_prefix("KUDDE").ok_or(NotKudde)?;
    if digits.is_empty() || !digits.bytes().all(|b| b.is_ascii_digit()) || digits.starts_with('0') {
        return Err(NotKudde);
    }
    if digits != "1" {
        // A later version's grammar is its own.
        return Err(Newer);
    }

    let (mut user, mut port, mut keys, mut addresses) = (None, None, None, None);
    for segment in segments {
        let (field, value) = segment.split_once('=').ok_or(NotKudde)?;
        if field.is_empty() || value.is_empty() {
            return Err(NotKudde);
        }
        let slot = match field {
            "u" => &mut user,
            "p" => &mut port,
            "k" => &mut keys,
            "a" => &mut addresses,
            _ => continue,
        };
        if slot.replace(value).is_some() {
            return Err(NotKudde);
        }
    }

    let user = user.filter(|u| user_ok(u)).ok_or(NotKudde)?;
    let port = match port {
        None => 22,
        Some(p) if !p.starts_with('0') && p.bytes().all(|b| b.is_ascii_digit()) => {
            p.parse::<u16>().ok().filter(|&p| p != 0).ok_or(NotKudde)?
        }
        Some(_) => return Err(NotKudde),
    };
    let fingerprints = list(keys.ok_or(NotKudde)?, MAX_KEYS, fingerprint_ok)?;
    let addresses = match addresses {
        Some(a) => list(a, MAX_ADDRESSES, host_ok)?,
        None => Vec::new(),
    };
    Ok(PairingCode {
        user: user.to_owned(),
        port,
        fingerprints,
        addresses,
    })
}

const MAX_LEN: usize = 1024;
const MAX_KEYS: usize = 8;
const MAX_ADDRESSES: usize = 5;

/// A `,` list of one to `max` distinct items, each passing `ok`.
fn list(value: &str, max: usize, ok: fn(&str) -> bool) -> Result<Vec<String>, PairingError> {
    let mut items: Vec<String> = Vec::new();
    for item in value.split(',') {
        if items.len() == max || !ok(item) || items.iter().any(|i| i == item) {
            return Err(PairingError::NotKudde);
        }
        items.push(item.to_owned());
    }
    Ok(items)
}

/// `SHA256:` and 43 characters of unpadded base64, as `ssh-keygen -l` prints it.
fn fingerprint_ok(fp: &str) -> bool {
    fp.strip_prefix("SHA256:").is_some_and(|b64| {
        b64.len() == 43
            && b64
                .bytes()
                .all(|b| b.is_ascii_alphanumeric() || b == b'+' || b == b'/')
    })
}

/// Time limits of the search: all of it, and how long a match waits for one
/// earlier in the code's list.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Record)]
pub struct SearchLimits {
    pub total_ms: u64,
    pub window_ms: u64,
}

/// What the search after a scan found (design D2).
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Enum)]
pub enum SearchOutcome {
    /// `address` answered with `fingerprint`, a key the code lists.
    Found {
        address: String,
        fingerprint: String,
        key_type: String,
    },
    /// No match; `address` is the first in the code's list that answered with
    /// another key. `ruled_out` holds every such key, for the rest of the visit.
    Mismatch {
        address: String,
        ruled_out: Vec<String>,
    },
    /// The system refuses the app any socket.
    NetworkOff,
    /// No key at all; `address` answered and refused the port.
    Refused {
        address: String,
    },
    /// No key and no refused port. `kind` is how the first address in the
    /// code's list ended (`NoAnswer` if it was still open at the limit, or
    /// with no addresses): after a scan the app shows one line for all of
    /// them, but a typed address searched alone shows today's text for it.
    NothingAnswered {
        kind: ReachKind,
    },
    Cancelled,
}

/// How one address ended.
#[derive(Debug, Clone, PartialEq, Eq)]
enum Dialed {
    Mismatch(String),
    NetworkOff,
    Failed(ReachKind),
}

/// The outcome without a match, from each address's end in the code's order
/// (`None`: still open when time ran out).
fn without_match(addresses: &[String], ends: &[Option<Dialed>]) -> SearchOutcome {
    let mut ruled_out: Vec<String> = Vec::new();
    let mut first_mismatch = None;
    for (i, end) in ends.iter().enumerate() {
        if let Some(Dialed::Mismatch(fp)) = end {
            first_mismatch.get_or_insert(i);
            if !ruled_out.contains(fp) {
                ruled_out.push(fp.clone());
            }
        }
    }
    if let Some(i) = first_mismatch {
        return SearchOutcome::Mismatch {
            address: addresses[i].clone(),
            ruled_out,
        };
    }
    if ends.contains(&Some(Dialed::NetworkOff)) {
        return SearchOutcome::NetworkOff;
    }
    // The machine answered, so the port is what to check.
    if let Some(i) = ends
        .iter()
        .position(|e| *e == Some(Dialed::Failed(ReachKind::Refused)))
    {
        return SearchOutcome::Refused {
            address: addresses[i].clone(),
        };
    }
    let kind = match ends.first() {
        Some(Some(Dialed::Failed(kind))) => *kind,
        _ => ReachKind::NoAnswer,
    };
    SearchOutcome::NothingAnswered { kind }
}

/// Accepts only a key the code lists, and keeps what was presented.
struct CodeKeys {
    listed: Vec<String>,
    presented: Arc<Mutex<Option<(String, String)>>>,
}

impl client::Handler for CodeKeys {
    type Error = russh::Error;

    async fn check_server_key(
        &mut self,
        server_public_key: &PublicKeyOrCertificate,
    ) -> Result<bool, Self::Error> {
        let PublicKeyOrCertificate::PublicKey { key, .. } = server_public_key else {
            return Ok(false);
        };
        let fingerprint = key.fingerprint(HashAlg::Sha256).to_string();
        let listed = self.listed.contains(&fingerprint);
        *self.presented.lock().unwrap() = Some((fingerprint, host_key_type(key)));
        Ok(listed)
    }
}

enum End {
    Match {
        fingerprint: String,
        key_type: String,
    },
    Other(Dialed),
}

/// One address: connect, and stop at the host key check. A refused key ends
/// the connection inside key exchange; an accepted one is dropped unused, so
/// no authentication request reaches any address.
async fn dial(host: String, port: u16, listed: Vec<String>) -> End {
    let presented = Arc::new(Mutex::new(None));
    let handler = CodeKeys {
        listed: listed.clone(),
        presented: presented.clone(),
    };
    let config = Arc::new(client::Config::default());
    let connected = client::connect(config, (host.as_str(), port), handler).await;
    let seen = presented.lock().unwrap().clone();
    match (connected, seen) {
        (Ok(handle), Some((fingerprint, key_type))) if listed.contains(&fingerprint) => {
            drop(handle);
            End::Match {
                fingerprint,
                key_type,
            }
        }
        (_, Some((fingerprint, _))) if !listed.contains(&fingerprint) => {
            End::Other(Dialed::Mismatch(fingerprint))
        }
        (Ok(_), _) => End::Other(Dialed::Failed(ReachKind::Other)),
        (Err(e), _) => End::Other(match connect_error(e) {
            SshError::NetworkPermissionOff => Dialed::NetworkOff,
            SshError::Connect { kind, .. } => Dialed::Failed(kind),
            _ => Dialed::Failed(ReachKind::Other),
        }),
    }
}

async fn search_async(
    addresses: &[String],
    port: u16,
    fingerprints: &[String],
    limits: SearchLimits,
    cancel: &SetupCancel,
) -> SearchOutcome {
    let deadline = Instant::now() + Duration::from_millis(limits.total_ms);
    let mut dials = tokio::task::JoinSet::new();
    for (i, address) in addresses.iter().enumerate() {
        let (address, listed) = (address.clone(), fingerprints.to_vec());
        dials.spawn(async move { (i, dial(address, port, listed).await) });
    }
    let mut ends: Vec<Option<Dialed>> = vec![None; addresses.len()];
    // The earliest match in list order so far, and when its window closes.
    let mut best: Option<(usize, String, String)> = None;
    let mut window_ends = None;
    let found = |(i, fingerprint, key_type): (usize, String, String)| SearchOutcome::Found {
        address: addresses[i].clone(),
        fingerprint,
        key_type,
    };
    loop {
        if let Some((i, ..)) = &best
            && ends[..*i].iter().all(Option::is_some)
        {
            // Nothing earlier in the list can still answer.
            return found(best.unwrap());
        }
        let wake = window_ends.map_or(deadline, |w: Instant| w.min(deadline));
        tokio::select! {
            () = cancel.cancelled() => return SearchOutcome::Cancelled,
            () = tokio::time::sleep_until(wake) => {
                // Dropping the set aborts every dial still running.
                return match best {
                    Some(b) => found(b),
                    None => without_match(addresses, &ends),
                };
            }
            joined = dials.join_next() => match joined {
                None => {
                    return match best {
                        Some(b) => found(b),
                        None => without_match(addresses, &ends),
                    };
                }
                Some(Err(_)) => {}
                Some(Ok((i, End::Match { fingerprint, key_type }))) => {
                    if best.as_ref().is_none_or(|(b, ..)| i < *b) {
                        best = Some((i, fingerprint, key_type));
                    }
                    window_ends.get_or_insert_with(|| {
                        Instant::now() + Duration::from_millis(limits.window_ms)
                    });
                }
                Some(Ok((i, End::Other(end)))) => ends[i] = Some(end),
            },
        }
    }
}

/// Searches for the machine of a scanned code: every address at once, at
/// most 20 seconds, a match waiting one second for an earlier one.
#[uniffi::export]
pub fn search_pairing_code(
    addresses: Vec<String>,
    port: u16,
    fingerprints: Vec<String>,
    cancel: Arc<SetupCancel>,
) -> Result<SearchOutcome, SshError> {
    search_pairing_code_limits(
        addresses,
        port,
        fingerprints,
        SearchLimits {
            total_ms: 20_000,
            window_ms: 1_000,
        },
        cancel,
    )
}

/// [`search_pairing_code`] with other limits (tests use short ones).
pub fn search_pairing_code_limits(
    addresses: Vec<String>,
    port: u16,
    fingerprints: Vec<String>,
    limits: SearchLimits,
    cancel: Arc<SetupCancel>,
) -> Result<SearchOutcome, SshError> {
    Ok(runtime()?.block_on(search_async(
        &addresses,
        port,
        &fingerprints,
        limits,
        &cancel,
    )))
}

#[cfg(test)]
mod tests {
    use super::*;
    use PairingError::{Newer, NotKudde};

    fn fp(c: char) -> String {
        format!("SHA256:{}", c.to_string().repeat(43))
    }

    fn ok(text: &str) -> PairingCode {
        parse_pairing_code(text).unwrap_or_else(|e| panic!("{text}: {e:?}"))
    }

    fn not_kudde(text: &str) {
        assert_eq!(parse_pairing_code(text), Err(NotKudde), "{text}");
    }

    #[test]
    fn the_scripts_code() {
        let code = ok(&format!(
            "KUDDE1;u=dev;p=8022;k={},{};a=198.51.100.5,workstation.local,192.0.2.10",
            fp('c'),
            fp('e')
        ));
        assert_eq!(
            code,
            PairingCode {
                user: "dev".into(),
                port: 8022,
                fingerprints: vec![fp('c'), fp('e')],
                addresses: vec![
                    "198.51.100.5".into(),
                    "workstation.local".into(),
                    "192.0.2.10".into()
                ],
            }
        );
    }

    #[test]
    fn field_order_is_free_and_port_defaults_to_22() {
        let code = ok(&format!("KUDDE1;a=192.0.2.10;k={};u=dev", fp('A')));
        assert_eq!(code.port, 22);
        assert_eq!(code.user, "dev");
        assert_eq!(code.addresses, vec!["192.0.2.10".to_string()]);
    }

    #[test]
    fn no_addresses_is_a_code() {
        let code = ok(&format!("KUDDE1;u=dev;k={}", fp('A')));
        assert!(code.addresses.is_empty());
    }

    #[test]
    fn unknown_fields_are_ignored() {
        let code = ok(&format!("KUDDE1;u=dev;x=later;k={};z=1,2", fp('A')));
        assert_eq!(code.fingerprints, vec![fp('A')]);
    }

    #[test]
    fn base64_alphabet_in_fingerprints() {
        let f = format!("SHA256:{}", "aZ09+/".repeat(7) + "x");
        assert_eq!(ok(&format!("KUDDE1;u=dev;k={f}")).fingerprints, vec![f]);
    }

    #[test]
    fn versions() {
        let rest = format!(";u=dev;k={}", fp('A'));
        assert_eq!(parse_pairing_code(&format!("KUDDE2{rest}")), Err(Newer));
        assert_eq!(parse_pairing_code(&format!("KUDDE10{rest}")), Err(Newer));
        // A newer version's own grammar is not judged by this one.
        assert_eq!(parse_pairing_code("KUDDE2;whatever"), Err(Newer));
        assert_eq!(parse_pairing_code("KUDDE2"), Err(Newer));
        assert_eq!(
            parse_pairing_code("KUDDE99999999999999999999;u=dev"),
            Err(Newer)
        );
        for v in [
            "KUDDE0", "KUDDE01", "KUDDE", "KUDDEx", "KUDDE1x", "kudde1", " KUDDE1", "KUDDE-1",
        ] {
            not_kudde(&format!("{v}{rest}"));
        }
    }

    #[test]
    fn other_texts() {
        for t in [
            "",
            "https://example.org/menu",
            "KUDDE1",
            "KUDDE1;",
            "hello;u=dev",
        ] {
            not_kudde(t);
        }
    }

    #[test]
    fn k_is_required_with_one_to_eight_well_formed_fingerprints() {
        not_kudde("KUDDE1;u=dev;a=192.0.2.10");
        let eight: Vec<String> = "abcdefgh".chars().map(fp).collect();
        assert_eq!(
            ok(&format!("KUDDE1;u=dev;k={}", eight.join(",")))
                .fingerprints
                .len(),
            8
        );
        let nine: Vec<String> = "abcdefghi".chars().map(fp).collect();
        not_kudde(&format!("KUDDE1;u=dev;k={}", nine.join(",")));
        for bad in [
            "SHA256:short".to_string(),
            format!("SHA256:{}", "a".repeat(42)),
            format!("SHA256:{}", "a".repeat(44)),
            format!("SHA256:{}=", "a".repeat(42)),
            format!("SHA256:{}-", "a".repeat(42)),
            format!("sha256:{}", "a".repeat(43)),
            format!("MD5:{}", "a".repeat(43)),
            "a".repeat(50),
        ] {
            not_kudde(&format!("KUDDE1;u=dev;k={bad}"));
        }
    }

    #[test]
    fn user_follows_the_machine_list_check() {
        not_kudde(&format!("KUDDE1;k={}", fp('A')));
        for bad in ["dev@corp.example.org", "-dev", "two words", &"u".repeat(65)] {
            not_kudde(&format!("KUDDE1;u={bad};k={}", fp('A')));
        }
        assert_eq!(
            ok(&format!("KUDDE1;u={};k={}", "u".repeat(64), fp('A')))
                .user
                .len(),
            64
        );
        assert_eq!(ok(&format!("KUDDE1;u=root;k={}", fp('A'))).user, "root");
    }

    #[test]
    fn port_is_1_to_65535_in_plain_digits() {
        assert_eq!(ok(&format!("KUDDE1;u=dev;p=1;k={}", fp('A'))).port, 1);
        assert_eq!(
            ok(&format!("KUDDE1;u=dev;p=65535;k={}", fp('A'))).port,
            65535
        );
        for bad in [
            "0",
            "65536",
            "022",
            "+22",
            "22x",
            " 22",
            "-1",
            "99999999999",
        ] {
            not_kudde(&format!("KUDDE1;u=dev;p={bad};k={}", fp('A')));
        }
    }

    #[test]
    fn at_most_five_addresses_each_checked() {
        let five = "a1,a2,a3,a4,a5";
        assert_eq!(
            ok(&format!("KUDDE1;u=dev;k={};a={five}", fp('A')))
                .addresses
                .len(),
            5
        );
        not_kudde(&format!("KUDDE1;u=dev;k={};a={five},a6", fp('A')));
        not_kudde(&format!("KUDDE1;u=dev;k={};a=-oProxyCommand", fp('A')));
        not_kudde(&format!("KUDDE1;u=dev;k={};a={}", fp('A'), "h".repeat(254)));
        assert_eq!(
            ok(&format!("KUDDE1;u=dev;k={};a={}", fp('A'), "h".repeat(253))).addresses[0].len(),
            253
        );
    }

    #[test]
    fn empty_values_items_and_segments() {
        for t in [
            format!("KUDDE1;u=;k={}", fp('A')),
            format!("KUDDE1;u=dev;k={};a=", fp('A')),
            format!("KUDDE1;u=dev;k={},", fp('A')),
            format!("KUDDE1;u=dev;k=,{}", fp('A')),
            format!("KUDDE1;u=dev;k={};a=192.0.2.10,,192.0.2.11", fp('A')),
            format!("KUDDE1;u=dev;;k={}", fp('A')),
            format!("KUDDE1;u=dev;k={};", fp('A')),
            format!("KUDDE1;u=dev;k={};x=", fp('A')),
            format!("KUDDE1;u=dev;k={};noequals", fp('A')),
            format!("KUDDE1;u=dev;k={};=v", fp('A')),
        ] {
            not_kudde(&t);
        }
    }

    #[test]
    fn a_field_twice_or_a_duplicate_item() {
        not_kudde(&format!("KUDDE1;u=dev;u=ops;k={}", fp('A')));
        not_kudde(&format!("KUDDE1;u=dev;k={};k={}", fp('A'), fp('B')));
        not_kudde(&format!("KUDDE1;u=dev;p=22;p=22;k={}", fp('A')));
        not_kudde(&format!("KUDDE1;u=dev;k={0},{0}", fp('A')));
        not_kudde(&format!(
            "KUDDE1;u=dev;k={};a=192.0.2.10,192.0.2.10",
            fp('A')
        ));
    }

    #[test]
    fn ascii_only() {
        not_kudde(&format!("KUDDE1;u=dév;k={}", fp('A')));
        not_kudde(&format!("KUDDE1;u=dev;k={};a=wörkstation.local", fp('A')));
        not_kudde(&format!("KUDDE1;u=dev;k={};x=é", fp('A')));
    }

    #[test]
    fn longer_than_1024_is_rejected_whole() {
        let base = format!("KUDDE1;u=dev;k={};a=192.0.2.10;x=", fp('A'));
        let fits = format!("{base}{}", "y".repeat(1024 - base.len()));
        assert_eq!(fits.len(), 1024);
        ok(&fits);
        not_kudde(&format!("{fits}y"));
        // A long address cut at 1,024 would be another valid address.
        let long = format!(
            "KUDDE1;u=dev;k={};a=192.0.2.10,{}",
            fp('A'),
            "h".repeat(1000)
        );
        not_kudde(&long);
    }

    mod ranking {
        use super::super::*;
        use crate::ssh::ReachKind;

        fn addrs(n: usize) -> Vec<String> {
            (1..=n).map(|i| format!("192.0.2.{i}")).collect()
        }

        #[test]
        fn a_mismatch_comes_first_with_every_key() {
            let ends = [
                Some(Dialed::Failed(ReachKind::Refused)),
                Some(Dialed::Mismatch("SHA256:b".into())),
                Some(Dialed::NetworkOff),
                Some(Dialed::Mismatch("SHA256:c".into())),
                Some(Dialed::Mismatch("SHA256:b".into())),
            ];
            assert_eq!(
                without_match(&addrs(5), &ends),
                SearchOutcome::Mismatch {
                    address: "192.0.2.2".into(),
                    ruled_out: vec!["SHA256:b".into(), "SHA256:c".into()],
                }
            );
        }

        #[test]
        fn network_off_before_refused() {
            let ends = [
                Some(Dialed::Failed(ReachKind::Refused)),
                Some(Dialed::NetworkOff),
            ];
            assert_eq!(without_match(&addrs(2), &ends), SearchOutcome::NetworkOff);
        }

        #[test]
        fn the_first_refused_address() {
            let ends = [
                Some(Dialed::Failed(ReachKind::NameNotFound)),
                None,
                Some(Dialed::Failed(ReachKind::Refused)),
                Some(Dialed::Failed(ReachKind::Refused)),
            ];
            assert_eq!(
                without_match(&addrs(4), &ends),
                SearchOutcome::Refused {
                    address: "192.0.2.3".into()
                }
            );
        }

        #[test]
        fn anything_else_is_nothing_answered_with_the_first_listed_kind() {
            let ends = [
                Some(Dialed::Failed(ReachKind::NameNotFound)),
                Some(Dialed::Failed(ReachKind::NoRoute)),
                Some(Dialed::Failed(ReachKind::NoAnswer)),
                Some(Dialed::Failed(ReachKind::Other)),
                None,
            ];
            assert_eq!(
                without_match(&addrs(5), &ends),
                SearchOutcome::NothingAnswered {
                    kind: ReachKind::NameNotFound
                }
            );
        }

        #[test]
        fn a_single_address_gives_its_own_kind() {
            for kind in [
                ReachKind::NoAnswer,
                ReachKind::NameNotFound,
                ReachKind::NoRoute,
                ReachKind::Other,
            ] {
                assert_eq!(
                    without_match(&addrs(1), &[Some(Dialed::Failed(kind))]),
                    SearchOutcome::NothingAnswered { kind },
                    "{kind:?}"
                );
            }
        }

        #[test]
        fn an_address_still_open_at_the_limit_did_not_answer() {
            let ends = [None, Some(Dialed::Failed(ReachKind::NoRoute))];
            assert_eq!(
                without_match(&addrs(2), &ends),
                SearchOutcome::NothingAnswered {
                    kind: ReachKind::NoAnswer
                }
            );
        }

        #[test]
        fn no_addresses_did_not_answer() {
            assert_eq!(
                without_match(&[], &[]),
                SearchOutcome::NothingAnswered {
                    kind: ReachKind::NoAnswer
                }
            );
        }
    }
}
