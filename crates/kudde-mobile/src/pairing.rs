//! The pairing code a desk shows as a QR code (openspec/changes/qr-pairing,
//! design D1): `KUDDE1;u=<user>;p=<port>;k=SHA256:<fp>,...;a=<addr>,...`.
//! Parsed here once, for every platform.

use crate::machines::{host_ok, user_ok};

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
}
