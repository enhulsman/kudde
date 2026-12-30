//! The search after a scan (openspec/changes/qr-pairing, design D2) against
//! in-process `russh::server`s on loopback addresses that share one port, as
//! a machine's addresses share the code's port. Each server records every
//! authentication request it gets: the search must send none.

use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use kudde_mobile::{
    ReachKind, SearchLimits, SearchOutcome, SetupCancel, search_pairing_code_limits,
};
use russh::keys::ssh_key::private::Ed25519Keypair;
use russh::keys::ssh_key::{HashAlg, PrivateKey};
use russh::server::{Auth, Msg, Session};
use russh::{Channel, MethodSet};
use tokio::net::TcpListener;

fn host_key(seed: u8) -> PrivateKey {
    PrivateKey::from(Ed25519Keypair::from_seed(&[seed; 32]))
}

fn fp(seed: u8) -> String {
    host_key(seed)
        .public_key()
        .fingerprint(HashAlg::Sha256)
        .to_string()
}

#[derive(Default)]
struct Seen {
    connections: u32,
    auth_requests: u32,
    channels: u32,
}

#[derive(Clone)]
struct Recorder(Arc<Mutex<Seen>>);

impl russh::server::Handler for Recorder {
    type Error = russh::Error;

    async fn auth_none(&mut self, _: &str) -> Result<Auth, Self::Error> {
        self.0.lock().unwrap().auth_requests += 1;
        Ok(Auth::reject())
    }
    async fn auth_password(&mut self, _: &str, _: &str) -> Result<Auth, Self::Error> {
        self.0.lock().unwrap().auth_requests += 1;
        Ok(Auth::reject())
    }
    async fn auth_publickey_offered(
        &mut self,
        _: &str,
        _: russh::server::PublicKeyOffer<'_>,
    ) -> Result<Auth, Self::Error> {
        self.0.lock().unwrap().auth_requests += 1;
        Ok(Auth::reject())
    }
    async fn auth_publickey(
        &mut self,
        _: &str,
        _: russh::server::VerifiedPublicKey<'_>,
    ) -> Result<Auth, Self::Error> {
        self.0.lock().unwrap().auth_requests += 1;
        Ok(Auth::reject())
    }
    async fn auth_keyboard_interactive<'a>(
        &'a mut self,
        _: &str,
        _: &str,
        _: Option<russh::server::Response<'a>>,
    ) -> Result<Auth, Self::Error> {
        self.0.lock().unwrap().auth_requests += 1;
        Ok(Auth::reject())
    }
    async fn channel_open_session(
        &mut self,
        _: Channel<Msg>,
        _: russh::server::ChannelOpenHandle,
        _: &mut Session,
    ) -> Result<(), Self::Error> {
        self.0.lock().unwrap().channels += 1;
        Ok(())
    }
}

/// How a test address behaves.
#[derive(Clone, Copy)]
enum Behaviour {
    /// Speaks SSH with this host key seed after the delay.
    Ssh { seed: u8, delay_ms: u64 },
    /// Accepts the connection and never says anything.
    Silent,
}

struct Desk {
    port: u16,
    seen: Vec<Arc<Mutex<Seen>>>,
    runtime: Option<tokio::runtime::Runtime>,
}

impl Drop for Desk {
    fn drop(&mut self) {
        if let Some(rt) = self.runtime.take() {
            rt.shutdown_background();
        }
    }
}

impl Desk {
    fn total(&self) -> Seen {
        let mut t = Seen::default();
        for s in &self.seen {
            let s = s.lock().unwrap();
            t.connections += s.connections;
            t.auth_requests += s.auth_requests;
            t.channels += s.channels;
        }
        t
    }
}

/// Listens on `127.0.0.<n>` for each entry, all on one port; addresses not
/// listed (127.0.0.9 and up) refuse that port.
fn desk(addresses: &[(u8, Behaviour)]) -> Desk {
    let runtime = tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .build()
        .unwrap();
    'port: for _ in 0..50 {
        let first = runtime
            .block_on(TcpListener::bind(format!("127.0.0.{}:0", addresses[0].0)))
            .unwrap();
        let port = first.local_addr().unwrap().port();
        let mut listeners = vec![first];
        for (n, _) in &addresses[1..] {
            match runtime.block_on(TcpListener::bind(format!("127.0.0.{n}:{port}"))) {
                Ok(l) => listeners.push(l),
                Err(_) => continue 'port,
            }
        }
        let mut seen = Vec::new();
        for (listener, (_, behaviour)) in listeners.into_iter().zip(addresses) {
            let record = Arc::new(Mutex::new(Seen::default()));
            seen.push(record.clone());
            let behaviour = *behaviour;
            runtime.spawn(async move {
                let mut held = Vec::new();
                loop {
                    let Ok((stream, _)) = listener.accept().await else {
                        return;
                    };
                    record.lock().unwrap().connections += 1;
                    match behaviour {
                        Behaviour::Silent => held.push(stream),
                        Behaviour::Ssh { seed, delay_ms } => {
                            let config = Arc::new(russh::server::Config {
                                keys: vec![host_key(seed)],
                                methods: MethodSet::server_supported(),
                                auth_rejection_time: Duration::from_millis(1),
                                auth_rejection_time_initial: Some(Duration::ZERO),
                                inactivity_timeout: Some(Duration::from_secs(30)),
                                ..Default::default()
                            });
                            let handler = Recorder(record.clone());
                            tokio::spawn(async move {
                                tokio::time::sleep(Duration::from_millis(delay_ms)).await;
                                if let Ok(running) =
                                    russh::server::run_stream(config, stream, handler).await
                                {
                                    let _ = running.await;
                                }
                            });
                        }
                    }
                }
            });
        }
        return Desk {
            port,
            seen,
            runtime: Some(runtime),
        };
    }
    panic!("no port free on every test address");
}

fn ssh(seed: u8) -> Behaviour {
    Behaviour::Ssh { seed, delay_ms: 0 }
}

fn search(desk_port: u16, addresses: &[&str], keys: &[u8], limits: SearchLimits) -> SearchOutcome {
    search_pairing_code_limits(
        addresses.iter().map(|a| a.to_string()).collect(),
        desk_port,
        keys.iter().map(|&k| fp(k)).collect(),
        limits,
        SetupCancel::new(),
    )
    .unwrap()
}

const LIMITS: SearchLimits = SearchLimits {
    total_ms: 20_000,
    window_ms: 1_000,
};

#[test]
fn the_earliest_listed_match_within_the_window_is_kept() {
    let d = desk(&[
        (
            2,
            Behaviour::Ssh {
                seed: 1,
                delay_ms: 300,
            },
        ),
        (3, ssh(1)),
    ]);
    match search(d.port, &["127.0.0.2", "127.0.0.3"], &[1], LIMITS) {
        SearchOutcome::Found {
            address,
            fingerprint,
            key_type,
        } => {
            assert_eq!(address, "127.0.0.2");
            assert_eq!(fingerprint, fp(1));
            assert_eq!(key_type, "ED25519");
        }
        other => panic!("{other:?}"),
    }
    assert_eq!(d.total().auth_requests, 0);
}

#[test]
fn a_later_listed_match_is_kept_when_the_earlier_one_is_too_slow() {
    let d = desk(&[
        (
            2,
            Behaviour::Ssh {
                seed: 1,
                delay_ms: 1_500,
            },
        ),
        (3, ssh(1)),
    ]);
    let limits = SearchLimits {
        total_ms: 20_000,
        window_ms: 300,
    };
    let started = Instant::now();
    match search(d.port, &["127.0.0.2", "127.0.0.3"], &[1], limits) {
        SearchOutcome::Found { address, .. } => assert_eq!(address, "127.0.0.3"),
        other => panic!("{other:?}"),
    }
    assert!(
        started.elapsed() < Duration::from_millis(1_400),
        "waited for the slow one"
    );
}

#[test]
fn any_listed_key_matches() {
    let d = desk(&[(2, ssh(7))]);
    match search(d.port, &["127.0.0.2"], &[1, 7, 9], LIMITS) {
        SearchOutcome::Found { fingerprint, .. } => assert_eq!(fingerprint, fp(7)),
        other => panic!("{other:?}"),
    }
}

#[test]
fn a_mismatch_never_stops_a_match_elsewhere() {
    let d = desk(&[(2, ssh(2)), (3, ssh(1))]);
    match search(d.port, &["127.0.0.2", "127.0.0.3"], &[1], LIMITS) {
        SearchOutcome::Found { address, .. } => assert_eq!(address, "127.0.0.3"),
        other => panic!("{other:?}"),
    }
}

#[test]
fn without_a_match_the_first_listed_mismatch_is_reported_with_every_key_ruled_out() {
    let d = desk(&[(2, ssh(2)), (3, ssh(3))]);
    match search(
        d.port,
        &["127.0.0.2", "127.0.0.3", "127.0.0.9"],
        &[1],
        LIMITS,
    ) {
        SearchOutcome::Mismatch { address, ruled_out } => {
            assert_eq!(address, "127.0.0.2");
            let mut got = ruled_out.clone();
            got.sort();
            let mut want = vec![fp(2), fp(3)];
            want.sort();
            assert_eq!(got, want);
        }
        other => panic!("{other:?}"),
    }
    let t = d.total();
    assert_eq!((t.auth_requests, t.channels), (0, 0));
    assert!(t.connections >= 2);
}

#[test]
fn a_refused_port_is_reported_for_the_first_such_address() {
    let d = desk(&[(2, Behaviour::Silent)]);
    let limits = SearchLimits {
        total_ms: 2_000,
        window_ms: 1_000,
    };
    match search(
        d.port,
        &["nothing.invalid", "127.0.0.9", "127.0.0.10"],
        &[1],
        limits,
    ) {
        SearchOutcome::Refused { address } => assert_eq!(address, "127.0.0.9"),
        other => panic!("{other:?}"),
    }
}

#[test]
fn nothing_answered_ends_as_soon_as_every_address_failed() {
    let d = desk(&[(2, Behaviour::Silent)]);
    let _ = d.port;
    let started = Instant::now();
    let outcome = search(
        1,
        &["nothing.invalid", "also-nothing.invalid"],
        &[1],
        LIMITS,
    );
    assert_eq!(
        outcome,
        SearchOutcome::NothingAnswered {
            kind: ReachKind::NameNotFound
        }
    );
    assert!(
        started.elapsed() < Duration::from_secs(10),
        "waited for the limit"
    );
}

#[test]
fn silence_ends_at_the_limit() {
    let d = desk(&[(2, Behaviour::Silent)]);
    let limits = SearchLimits {
        total_ms: 400,
        window_ms: 1_000,
    };
    let started = Instant::now();
    assert_eq!(
        search(d.port, &["127.0.0.2"], &[1], limits),
        SearchOutcome::NothingAnswered {
            kind: ReachKind::NoAnswer
        }
    );
    let took = started.elapsed();
    assert!(
        took >= Duration::from_millis(350) && took < Duration::from_secs(3),
        "{took:?}"
    );
}

#[test]
fn cancel_stops_every_dial() {
    let d = desk(&[(2, Behaviour::Silent), (3, Behaviour::Silent)]);
    let cancel = SetupCancel::new();
    let c = cancel.clone();
    std::thread::spawn(move || {
        std::thread::sleep(Duration::from_millis(200));
        c.cancel();
    });
    let started = Instant::now();
    let outcome = search_pairing_code_limits(
        vec!["127.0.0.2".into(), "127.0.0.3".into()],
        d.port,
        vec![fp(1)],
        LIMITS,
        cancel,
    )
    .unwrap();
    assert_eq!(outcome, SearchOutcome::Cancelled);
    assert!(started.elapsed() < Duration::from_secs(3));
}

#[test]
fn no_addresses_is_nothing_answered() {
    assert_eq!(
        search(22, &[], &[1], LIMITS),
        SearchOutcome::NothingAnswered {
            kind: ReachKind::NoAnswer
        }
    );
}

/// A typed address after held keys is searched alone; its failure keeps
/// today's kind, so step 1 can show today's text for it.
#[test]
fn a_typed_name_that_does_not_resolve_says_so() {
    assert_eq!(
        search(22, &["nothing.invalid"], &[1], LIMITS),
        SearchOutcome::NothingAnswered {
            kind: ReachKind::NameNotFound
        }
    );
}
