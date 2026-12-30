uniffi::setup_scaffolding!();

mod hub;
pub mod keys_row;
mod link;
mod machines;
mod pairing;
mod password_setup;
mod ssh;
mod synthetic;
#[cfg(feature = "vt")]
mod term;
#[cfg(feature = "vt")]
mod vt;

pub use pairing::{
    PairingCode, PairingError, SearchLimits, SearchOutcome, parse_pairing_code,
    search_pairing_code, search_pairing_code_limits,
};
pub use password_setup::{
    ProbeOutcome, SetupCancel, SetupLimits, SetupListener, SetupOutcome, SetupPassword,
    probe_password_methods, setup_with_password, setup_with_password_limits,
};
#[cfg(feature = "spike")]
pub use ssh::ssh_run_spike;
pub use ssh::{
    REMOTE_COMMAND, ReachKind, SignError, SshError, SshRun, SshSigner, authorized_keys_line,
    host_key_fingerprint_command, setup_command, ssh_public_key_line,
};

pub use hub::push::{AlertsRegistration, AlertsView, PushRegistration, PushStatusView};
pub use hub::{
    AgentAttention, AgentRow, HubError, HubSnapshot, MachineState, MachineView, OtherTerminal,
    PinOutcome, SubAgent,
};

use std::sync::{Arc, Mutex};

/// The core's crate version, shown by the app to prove the bridge works.
#[uniffi::export]
pub fn core_version() -> String {
    env!("CARGO_PKG_VERSION").to_owned()
}

#[derive(Debug, uniffi::Error)]
pub enum VtError {
    /// This build of the core does not include libghostty-vt (the `vt` feature).
    Unavailable,
    Engine {
        detail: String,
    },
}

impl std::fmt::Display for VtError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            VtError::Unavailable => {
                f.write_str("built without the terminal engine (the vt feature)")
            }
            VtError::Engine { detail } => f.write_str(detail),
        }
    }
}

impl std::error::Error for VtError {}

#[cfg(feature = "vt")]
impl From<vt::Failure> for VtError {
    fn from(f: vt::Failure) -> Self {
        VtError::Engine {
            detail: f.to_string(),
        }
    }
}

/// Local engine defaults; the first sixteen ANSI palette entries only.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct TerminalTheme {
    pub fg: u32,
    pub bg: u32,
    pub ansi: Vec<u32>,
}

impl TerminalTheme {
    fn validate(&self) -> Result<(), VtError> {
        if self.ansi.len() != 16 {
            return Err(VtError::Engine {
                detail: "terminal theme ansi must have 16 entries".into(),
            });
        }
        Ok(())
    }
}

/// A libghostty-vt terminal for the device smoke test (task M0.5): feed it
/// output, read frames in the format documented in `vt/mod.rs`.
#[derive(uniffi::Object)]
pub struct TerminalSpike {
    #[cfg(feature = "vt")]
    inner: Mutex<vt::Terminal>,
}

#[uniffi::export]
impl TerminalSpike {
    #[uniffi::constructor]
    pub fn new(cols: u16, rows: u16) -> Result<Arc<Self>, VtError> {
        #[cfg(feature = "vt")]
        {
            Ok(Arc::new(TerminalSpike {
                inner: Mutex::new(vt::Terminal::new(cols, rows)?),
            }))
        }
        #[cfg(not(feature = "vt"))]
        {
            let _ = (cols, rows);
            Err(VtError::Unavailable)
        }
    }

    pub fn feed(&self, bytes: Vec<u8>) {
        #[cfg(feature = "vt")]
        self.lock().write(&bytes);
        #[cfg(not(feature = "vt"))]
        let _ = bytes;
    }

    pub fn frame(&self) -> Result<Vec<u8>, VtError> {
        #[cfg(feature = "vt")]
        {
            Ok(self.lock().frame()?)
        }
        #[cfg(not(feature = "vt"))]
        Err(VtError::Unavailable)
    }

    pub fn text(&self) -> Result<String, VtError> {
        #[cfg(feature = "vt")]
        {
            Ok(self.lock().text()?)
        }
        #[cfg(not(feature = "vt"))]
        Err(VtError::Unavailable)
    }
}

#[cfg(feature = "vt")]
impl TerminalSpike {
    fn lock(&self) -> std::sync::MutexGuard<'_, vt::Terminal> {
        // A panic while holding the lock cannot leave the terminal half-updated
        // in a way that matters for the spike, so a poisoned lock is reused.
        self.inner
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner)
    }
}

/// Receives the hub's snapshots, whole, on a background thread. Implemented
/// in Kotlin; it should hand the snapshot to the UI thread and return.
#[uniffi::export(foreign)]
pub trait HubListener: Send + Sync {
    fn on_snapshot(&self, snapshot: HubSnapshot);
}

/// The app's connections to its machines (see `hub/mod.rs`). Starts
/// suspended: call [`Hub::resume`] in the foreground.
#[derive(uniffi::Object)]
pub struct Hub {
    core: Arc<hub::HubCore>,
    runtime: Mutex<Option<tokio::runtime::Runtime>>,
    /// The chats held for the terminals viewed most recently (design D12).
    chats: Mutex<hub::chat_core::Held<Arc<hub::chat::Chat>>>,
}

#[uniffi::export]
impl Hub {
    /// `data_dir` holds the machine list and seen turns (app-private, not
    /// backed up); `spki_der` is the phone key's public half.
    #[uniffi::constructor]
    pub fn new(
        data_dir: String,
        spki_der: Vec<u8>,
        signer: Arc<dyn SshSigner>,
        listener: Arc<dyn HubListener>,
    ) -> Result<Arc<Self>, HubError> {
        let key = ssh::public_key_from_spki(&spki_der).map_err(|e| HubError::Invalid {
            detail: e.to_string(),
        })?;
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .thread_name("kudde-hub")
            .enable_all()
            .build()
            .map_err(|e| HubError::Invalid {
                detail: format!("could not start the connection runtime: {e}"),
            })?;
        let dialer = Arc::new(link::SshDialer { key, signer });
        let core = {
            let _entered = runtime.enter();
            hub::HubCore::start(data_dir.into(), dialer)
        };
        let mut snapshots = core.subscribe();
        runtime.spawn(async move {
            loop {
                let snapshot = snapshots.borrow_and_update().clone();
                let listener = listener.clone();
                // Kotlin code runs off the runtime's worker threads.
                if tokio::task::spawn_blocking(move || listener.on_snapshot(snapshot))
                    .await
                    .is_err()
                    || snapshots.changed().await.is_err()
                {
                    return;
                }
            }
        });
        Ok(Arc::new(Hub {
            core,
            runtime: Mutex::new(Some(runtime)),
            chats: Mutex::new(hub::chat_core::Held::new()),
        }))
    }

    pub fn snapshot(&self) -> HubSnapshot {
        self.core.snapshot()
    }

    /// The app is in the foreground: connect every machine.
    pub fn resume(&self) {
        self.core.resume();
    }

    /// Every return to the foreground: machines waiting for the Network
    /// permission or out a backoff try again now.
    pub fn foreground(&self) {
        self.core.foreground();
    }

    /// The app has been in the background for 60 s: close every connection.
    pub fn suspend(&self) {
        self.core.suspend();
    }

    /// Try again now, after a fingerprint prompt or when the person asks.
    pub fn retry(&self) {
        self.core.retry();
    }

    pub fn add_machine(
        &self,
        name: String,
        host: String,
        port: u16,
        user: String,
    ) -> Result<(), HubError> {
        self.core.add_machine(&name, &host, port, &user)
    }

    pub fn update_machine(
        &self,
        name: String,
        host: String,
        port: u16,
        user: String,
    ) -> Result<(), HubError> {
        self.core.update_machine(&name, &host, port, &user)
    }

    pub fn remove_machine(&self, name: String) -> Result<(), HubError> {
        self.core.remove_machine(&name)
    }

    pub fn confirm_host_key(&self, name: String, fingerprint: String) -> Result<(), HubError> {
        self.core.confirm_host_key(&name, &fingerprint)
    }

    pub fn forget_host_key(&self, name: String) -> Result<(), HubError> {
        self.core.forget_host_key(&name)
    }

    /// A new machine found by a scanned code: listed with its key confirmed
    /// and held, so nothing connects to it before step 2 releases it.
    pub fn add_machine_pinned(
        &self,
        name: String,
        host: String,
        port: u16,
        user: String,
        fingerprint: String,
    ) -> Result<(), HubError> {
        self.core
            .add_machine_pinned(&name, &host, port, &user, &fingerprint)
    }

    /// Step 1 for an unpinned machine that never connected, found by a
    /// scanned code: it is replaced by the new one, pinned and held.
    pub fn replace_machine_pinned(
        &self,
        old_name: String,
        name: String,
        host: String,
        port: u16,
        user: String,
        fingerprint: String,
    ) -> Result<(), HubError> {
        self.core
            .replace_machine_pinned(&old_name, &name, &host, port, &user, &fingerprint)
    }

    /// A listed machine found by a scanned code: its address and pin, held
    /// if it never connected. `KeyChanged` writes nothing: ask for a retry,
    /// and the changed-key screen follows.
    pub fn update_machine_pinned(
        &self,
        name: String,
        host: String,
        port: u16,
        user: String,
        fingerprint: String,
    ) -> Result<PinOutcome, HubError> {
        self.core
            .update_machine_pinned(&name, &host, port, &user, &fingerprint)
    }

    /// Step 2's "Connect", or the password way's run: a held machine's
    /// first attempt starts.
    pub fn release_machine(&self, name: String) -> Result<(), HubError> {
        self.core.release_machine(&name)
    }

    /// This phone's UnifiedPush registration, or None when alerts are off;
    /// machines get it (or lose this phone's entry) at their next connection.
    pub fn set_push(&self, registration: Option<PushRegistration>) {
        self.core.set_push(registration);
    }

    /// "Send test alert": fails when the machine is not connected or alerts are off.
    pub fn send_test(&self, machine: String) -> Result<(), HubError> {
        self.core.send_test(&machine)
    }

    /// "Mute alerts" (`muted`) or "Unmute alerts" for the agent in the
    /// terminal `address` on `machine` (mute-session). The caller supplies
    /// the PID it saw and the process start when known. Blocks until the
    /// machine answers: call it off the main thread.
    pub fn set_muted(
        &self,
        machine: String,
        address: String,
        muted: bool,
        pid: i64,
        start: Option<u64>,
    ) -> Result<(), HubError> {
        let core = self.core.clone();
        self.core
            .runtime()
            .block_on(async move { core.set_muted(&machine, &address, muted, pid, start).await })
    }

    pub fn mark_seen(&self, machine: String, address: String) {
        self.core.mark_seen(&machine, &address);
    }

    /// The terminal's visible screen as plain text, for a tab overview tile
    /// (spaces-navigation D11), or None when the desk gives none. Reads only:
    /// it does not open the terminal and does not mark it seen. Blocks: call
    /// it off the main thread.
    pub fn read_screen(&self, machine: String, address: String) -> Option<String> {
        let core = self.core.clone();
        self.core
            .runtime()
            .block_on(async move { core.read_screen_async(&machine, &address).await })
    }

    /// The machine list as JSON, without host keys, for the system file picker.
    pub fn export_machines(&self) -> String {
        self.core.export_machines()
    }

    /// Adds the machines of an export that are not listed yet; returns how many.
    pub fn import_machines(&self, json: String) -> Result<u32, HubError> {
        self.core.import_machines(&json)
    }

    /// The "New" sheet opened on `machine`: an agents check that failed runs
    /// again (the sheet's choices are in `MachineView.start`).
    pub fn start_sheet_opened(&self, machine: String) {
        self.core.start_sheet_opened(&machine);
    }

    /// Starts a terminal at `place` (from `MachineView.start`), running the
    /// machine's shell, or `agent` (a `StartAgent.word`). Blocks until the
    /// machine answers: call it off the main thread. Returns the new
    /// terminal's address; the error's text is for the sheet.
    pub fn start_terminal(
        &self,
        machine: String,
        place: hub::start::StartPlace,
        agent: Option<String>,
    ) -> Result<String, HubError> {
        let core = self.core.clone();
        self.core
            .runtime()
            .block_on(async move { core.start_terminal(&machine, place, agent).await })
    }

    /// Renames a space, tab or pane in `machine`'s desk layout to `name`
    /// (rename-from-phone): "" removes a pane's name, gives a tab its number
    /// and a space its folder. Blocks until the machine answers, retries a
    /// write the desk overtook up to three tries in all: call it off the main
    /// thread.
    pub fn rename(
        &self,
        machine: String,
        target: hub::rename::RenameTarget,
        name: String,
    ) -> hub::rename::RenameOutcome {
        let core = self.core.clone();
        self.core
            .runtime()
            .block_on(async move { core.rename(&machine, target, name).await })
    }

    /// The chat of the terminal `address` on `machine`: the one held when it
    /// was viewed lately (its rows and where reading stopped), else a new
    /// one. Poll it off the main thread; call `leave` when it goes off
    /// screen.
    pub fn open_chat(&self, machine: String, address: String) -> Arc<hub::chat::Chat> {
        let key = format!("{machine}/{address}");
        let core = self.core.clone();
        self.chats.lock().unwrap().open(&key, || {
            Arc::new(hub::chat::Chat::new(core, machine, address))
        })
    }

    /// The Changes view of the terminal `address` on `machine`: a new one per
    /// visit, dropped on leaving (changes-view design D5). Call it off the
    /// main thread; call `leave` when the screen goes off.
    pub fn open_changes(&self, machine: String, address: String) -> Arc<hub::changes::Changes> {
        Arc::new(hub::changes::Changes::new(
            self.core.clone(),
            machine,
            address,
        ))
    }

    /// Android asked to free memory: every held chat but the one on screen
    /// goes.
    pub fn trim_chats(&self, shown_machine: Option<String>, shown_address: Option<String>) {
        let shown = shown_machine
            .zip(shown_address)
            .map(|(m, a)| format!("{m}/{a}"));
        self.chats.lock().unwrap().trim(shown.as_deref());
    }

    /// Opens a terminal, at the phone's size when `at_phone_size` (the app,
    /// since phone check round 2), else to watch; `phone_cols` x `phone_rows`
    /// is the phone's own grid. The listener hears frames and states.
    #[uniffi::method(default(theme = None))]
    #[allow(clippy::too_many_arguments)] // Keep the new optional argument last for bindings.
    pub fn open_terminal(
        &self,
        machine: String,
        address: String,
        phone_cols: u16,
        phone_rows: u16,
        at_phone_size: bool,
        listener: Arc<dyn TerminalListener>,
        theme: Option<TerminalTheme>,
    ) -> Result<Arc<TerminalView>, VtError> {
        if let Some(theme) = &theme {
            theme.validate()?;
        }
        Ok(self.terminal(
            machine,
            address,
            (phone_cols, phone_rows),
            at_phone_size,
            false,
            listener,
            theme,
        ))
    }

    /// Watches a sibling pane of the open tab: an observer attach at the
    /// desk's grid that never takes over (live-sibling-panes). Unlike the
    /// shown pane, it reports `Attaching` while a desk resize reattaches it,
    /// so its old grid no longer seeds a swipe. With a `theme` the engine paints
    /// the app's colours from the first frame, so a swipe preview never shows the
    /// default palette.
    #[uniffi::method(default(theme = None))]
    pub fn watch_terminal(
        &self,
        machine: String,
        address: String,
        listener: Arc<dyn TerminalListener>,
        theme: Option<TerminalTheme>,
    ) -> Result<Arc<TerminalView>, VtError> {
        if let Some(theme) = &theme {
            theme.validate()?;
        }
        Ok(self.terminal(machine, address, (1, 1), false, true, listener, theme))
    }
}

impl Hub {
    #[allow(clippy::too_many_arguments)]
    fn terminal(
        &self,
        machine: String,
        address: String,
        (phone_cols, phone_rows): (u16, u16),
        at_phone_size: bool,
        observer: bool,
        listener: Arc<dyn TerminalListener>,
        theme: Option<TerminalTheme>,
    ) -> Arc<TerminalView> {
        #[cfg(feature = "vt")]
        {
            let spawned = listener_sink(listener);
            let pending = spawned.as_ref().map(|(_, p)| p.clone()).unwrap_or_default();
            let term = spawned.map(|(sink, _)| {
                term::spawn(
                    &self.core,
                    &machine,
                    &address,
                    (phone_cols, phone_rows),
                    match (at_phone_size, observer) {
                        (_, true) => term::Role::Sibling,
                        (true, false) => term::Role::Lead,
                        (false, false) => term::Role::Watch,
                    },
                    Arc::new(sink),
                    Arc::default(),
                    theme,
                )
            });
            Arc::new(TerminalView {
                term: Mutex::new(term),
                keys: Mutex::new(keys_row::KeysRow::default()),
                pending,
            })
        }
        #[cfg(not(feature = "vt"))]
        {
            let _ = (
                machine,
                address,
                phone_cols,
                phone_rows,
                at_phone_size,
                observer,
                theme,
            );
            listener.on_state(TermState {
                phase: TermPhase::Failed {
                    detail: VtError::Unavailable.to_string(),
                },
                cols: 0,
                rows: 0,
            });
            Arc::new(TerminalView {
                keys: Mutex::new(keys_row::KeysRow::default()),
            })
        }
    }
}

impl Drop for Hub {
    fn drop(&mut self) {
        self.core.shutdown();
        let runtime = self.runtime.get_mut().unwrap_or_else(|e| e.into_inner());
        if let Some(runtime) = runtime.take() {
            // Never block the thread that dropped the last reference.
            runtime.shutdown_background();
        }
    }
}

/// What became of compose text handed to [`TerminalView::paste`].
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum PasteOutcome {
    /// Handed to the terminal: attached, or attaching on a live connection
    /// (delivered once attached).
    Sent,
    /// Nothing sent: a line break, and the program did not ask for bracketed
    /// paste, so each line would run as if Enter were pressed (issue #22).
    Refused,
    /// Nothing sent: the machine is not connected, the attach failed and waits
    /// to be tried again, or the terminal ended or was closed.
    NotAttached,
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum TermPhase {
    /// The machine is not connected; the terminal reattaches when it is.
    Waiting,
    Attaching,
    Watching,
    Typing,
    /// The terminal itself ended.
    Ended {
        reason: String,
    },
    /// The attach failed; tried again shortly.
    Failed {
        detail: String,
    },
}

#[derive(Clone, Debug, PartialEq, Eq, uniffi::Record)]
pub struct TermState {
    pub phase: TermPhase,
    /// The grid the frames have; 0 before the first attach.
    pub cols: u16,
    pub rows: u16,
}

/// Receives an open terminal's frames, states and interrupt reports, in
/// order, on one background thread. Implemented in Kotlin.
#[uniffi::export(foreign)]
pub trait TerminalListener: Send + Sync {
    fn on_frame(&self, frame: Vec<u8>);
    fn on_state(&self, state: TermState);
    fn on_interrupt(&self, report: String);
}

/// A keys-row key (terminal-input spec, "A keys row for keys the phone
/// keyboard lacks").
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RowKeyTap {
    Esc,
    Tab,
    ShiftTab,
    Ctrl,
    Alt,
    Up,
    Down,
    Left,
    Right,
    Enter,
    CtrlC,
    Home,
    End,
    PageUp,
    PageDown,
    Delete,
    F {
        number: u8,
    },
    CtrlChar {
        text: String,
    },
    /// A symbol key such as `|`; only its first character counts.
    Symbol {
        text: String,
    },
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum ArrowDirection {
    Up,
    Down,
    Left,
    Right,
}

/// The sticky modifiers waiting for the next key.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, uniffi::Record)]
pub struct Armed {
    pub ctrl: bool,
    pub alt: bool,
}

/// One open terminal (see `term.rs`). Closing it, or dropping it, detaches.
#[derive(uniffi::Object)]
pub struct TerminalView {
    #[cfg(feature = "vt")]
    term: Mutex<Option<term::Term>>,
    keys: Mutex<keys_row::KeysRow>,
    /// States sent to the listener and not yet handed over (review 153 F1).
    #[cfg(feature = "vt")]
    pending: Arc<std::sync::atomic::AtomicUsize>,
}

#[cfg(feature = "vt")]
struct ListenerSink {
    tx: std::sync::mpsc::Sender<SinkItem>,
    pending: Arc<std::sync::atomic::AtomicUsize>,
}

#[cfg(feature = "vt")]
impl TerminalView {
    /// [`TerminalView::state_pending`]; `between` runs between its two reads,
    /// so a test can land the task's writes there. The size first, the count
    /// last: the task counts its Attaching before it marks the size handled,
    /// so a handled size read here means the count read after includes that
    /// state, unless the listener already took it (review 192).
    fn pending_between(&self, between: impl FnOnce()) -> bool {
        let unhandled = self
            .term
            .lock()
            .unwrap()
            .as_ref()
            .is_some_and(term::Term::size_unhandled);
        between();
        unhandled || self.pending.load(std::sync::atomic::Ordering::SeqCst) > 0
    }
}

/// The listener's sink and the count of its states still on their way. One
/// thread per open terminal keeps the listener's calls in order; a state
/// counts until `on_state` has returned. None when the thread cannot start.
#[cfg(feature = "vt")]
fn listener_sink(
    listener: Arc<dyn TerminalListener>,
) -> Option<(ListenerSink, Arc<std::sync::atomic::AtomicUsize>)> {
    use std::sync::atomic::Ordering;
    let (tx, rx) = std::sync::mpsc::channel::<SinkItem>();
    let pending = Arc::new(std::sync::atomic::AtomicUsize::new(0));
    let delivered = pending.clone();
    std::thread::Builder::new()
        .name("kudde-term".into())
        .spawn(move || {
            let delivery = std::panic::AssertUnwindSafe(|| {
                while let Ok(item) = rx.recv() {
                    match item {
                        SinkItem::Frame(f) => listener.on_frame(f),
                        SinkItem::State(s) => {
                            listener.on_state(s);
                            delivered.fetch_sub(1, Ordering::SeqCst);
                        }
                        SinkItem::Interrupt(r) => listener.on_interrupt(r),
                    }
                }
            });
            if std::panic::catch_unwind(delivery).is_err() {
                // A listener that failed hears nothing more: its watch stays
                // pending for good, so its grid never seeds a swipe (review 182 F3).
                delivered.fetch_add(1, Ordering::SeqCst);
            }
        })
        .ok()?;
    Some((
        ListenerSink {
            tx,
            pending: pending.clone(),
        },
        pending,
    ))
}

#[cfg(feature = "vt")]
enum SinkItem {
    Frame(Vec<u8>),
    State(TermState),
    Interrupt(String),
}

#[cfg(feature = "vt")]
impl term::TermSink for ListenerSink {
    fn frame(&self, bytes: Vec<u8>) {
        let _ = self.tx.send(SinkItem::Frame(bytes));
    }
    fn state(&self, state: TermState) {
        use std::sync::atomic::Ordering;
        // Counted before it is queued, so the listener thread never sees it uncounted.
        // Never taken back when the send fails: the listener is gone, and
        // its watch stays pending (review 182 F3).
        self.pending.fetch_add(1, Ordering::SeqCst);
        let _ = self.tx.send(SinkItem::State(state));
    }
    fn interrupted(&self, report: String) {
        let _ = self.tx.send(SinkItem::Interrupt(report));
    }
}

impl TerminalView {
    #[cfg(feature = "vt")]
    fn term(&self) -> std::sync::MutexGuard<'_, Option<term::Term>> {
        self.term
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner)
    }

    #[cfg(feature = "vt")]
    fn send(&self, cmd: term::Cmd) {
        if let Some(term) = self.term().as_ref() {
            let _ = term.send(cmd);
        }
    }

    #[cfg(feature = "vt")]
    fn press(&self, key: keys_row::Key, mods: keys_row::Mods) {
        self.send(term::Cmd::Key(key, mods));
    }

    #[cfg(not(feature = "vt"))]
    fn press(&self, _key: keys_row::Key, _mods: keys_row::Mods) {}

    fn keys(&self) -> std::sync::MutexGuard<'_, keys_row::KeysRow> {
        self.keys
            .lock()
            .unwrap_or_else(std::sync::PoisonError::into_inner)
    }

    fn armed_now(&self) -> Armed {
        let m = self.keys().armed();
        Armed {
            ctrl: m.ctrl,
            alt: m.alt,
        }
    }
}

#[uniffi::export]
impl TerminalView {
    /// Updates local engine colours without writing to the connection.
    pub fn set_theme(&self, theme: TerminalTheme) -> Result<(), VtError> {
        theme.validate()?;
        #[cfg(feature = "vt")]
        {
            self.send(term::Cmd::Theme(theme));
            Ok(())
        }
        #[cfg(not(feature = "vt"))]
        {
            let _ = theme;
            Err(VtError::Unavailable)
        }
    }

    /// A keys-row tap; returns the modifiers now held (the row shows them).
    pub fn tap(&self, key: RowKeyTap) -> Armed {
        use keys_row::RowKey;
        let row = match key {
            RowKeyTap::Esc => RowKey::Esc,
            RowKeyTap::Tab => RowKey::Tab,
            RowKeyTap::ShiftTab => RowKey::ShiftTab,
            RowKeyTap::Ctrl => RowKey::Ctrl,
            RowKeyTap::Alt => RowKey::Alt,
            RowKeyTap::Up => RowKey::Up,
            RowKeyTap::Down => RowKey::Down,
            RowKeyTap::Left => RowKey::Left,
            RowKeyTap::Right => RowKey::Right,
            RowKeyTap::Enter => RowKey::Enter,
            RowKeyTap::CtrlC => RowKey::CtrlC,
            RowKeyTap::Home => RowKey::Home,
            RowKeyTap::End => RowKey::End,
            RowKeyTap::PageUp => RowKey::PageUp,
            RowKeyTap::PageDown => RowKey::PageDown,
            RowKeyTap::Delete => RowKey::Delete,
            RowKeyTap::F { number } => RowKey::F(number),
            RowKeyTap::CtrlChar { text } => match text.as_bytes() {
                [c @ b'a'..=b'z'] => RowKey::CtrlChar(char::from(*c)),
                _ => return self.armed_now(),
            },
            RowKeyTap::Symbol { text } => match text.chars().next() {
                Some(c) => RowKey::Symbol(c),
                None => return self.armed_now(),
            },
        };
        let pressed = self.keys().tap(row);
        if let Some((k, m)) = pressed {
            self.press(k, m);
        }
        self.armed_now()
    }

    /// Text from the terminal keyboard; each character takes any armed
    /// modifier. Returns the modifiers still held.
    pub fn type_text(&self, text: String) -> Armed {
        for c in text.chars() {
            let key = match c {
                '\n' | '\r' => keys_row::RowKey::Enter,
                c => keys_row::RowKey::Typed(c),
            };
            let pressed = self.keys().tap(key);
            if let Some((k, m)) = pressed {
                self.press(k, m);
            }
        }
        self.armed_now()
    }

    /// A text key activates only against the typing attachment live now.
    pub fn type_plain(&self, text: String, enter: bool) -> Armed {
        #[cfg(feature = "vt")]
        let activated = tokio::time::Instant::now();
        #[cfg(feature = "vt")]
        let term = self.term();
        #[cfg(feature = "vt")]
        let attachment = term.as_ref().and_then(term::Term::typing_attachment);
        if text.is_empty()
            || text.chars().take(201).count() > 200
            || text
                .chars()
                .any(|c| c.is_control() || matches!(c, '\u{2028}' | '\u{2029}'))
        {
            return self.armed_now();
        }
        *self.keys() = keys_row::KeysRow::default();
        #[cfg(feature = "vt")]
        if let Some((term, attachment)) = term.as_ref().zip(attachment) {
            term.type_plain(attachment, text, enter, activated);
        }
        #[cfg(not(feature = "vt"))]
        let _ = enter;
        self.armed_now()
    }

    /// Starts a gesture against the typing attachment live now.
    pub fn begin_arrows(&self) -> Option<u64> {
        #[cfg(feature = "vt")]
        return self.term().as_mut()?.begin_arrows();
        #[cfg(not(feature = "vt"))]
        None
    }

    /// Sends one step, or offers one repeat tick. Busy repeat ticks are skipped.
    /// No result means the gesture's attachment is no longer live.
    pub fn arrow(&self, drag: u64, direction: ArrowDirection, repeat: bool) -> Option<Armed> {
        #[cfg(feature = "vt")]
        {
            use keys_row::Key;
            let key = match direction {
                ArrowDirection::Up => Key::Up,
                ArrowDirection::Down => Key::Down,
                ArrowDirection::Left => Key::Left,
                ArrowDirection::Right => Key::Right,
            };
            let active = self.term().as_ref()?.arrow(drag, key, repeat, || {
                std::mem::take(&mut *self.keys()).armed()
            });
            active.then(|| self.armed_now())
        }
        #[cfg(not(feature = "vt"))]
        {
            let _ = (drag, direction, repeat);
            None
        }
    }

    pub fn cancel_arrow_repeat(&self, drag: u64) {
        #[cfg(feature = "vt")]
        if let Some(term) = self.term().as_ref() {
            term.cancel_arrow_repeat(drag);
        }
        #[cfg(not(feature = "vt"))]
        let _ = drag;
    }

    pub fn end_arrows(&self, drag: u64) {
        #[cfg(feature = "vt")]
        if let Some(term) = self.term().as_mut() {
            term.end_arrows(drag);
        }
        #[cfg(not(feature = "vt"))]
        let _ = drag;
    }

    pub fn backspace(&self) -> Armed {
        let mods = {
            let mut keys = self.keys();
            let m = keys.armed();
            *keys = keys_row::KeysRow::default();
            m
        };
        self.press(keys_row::Key::Backspace, mods);
        self.armed_now()
    }

    pub fn armed(&self) -> Armed {
        self.armed_now()
    }

    /// Compose text, as a bracketed paste without Enter. Sent only when the
    /// terminal can take it: refused, with nothing sent, when it has a line
    /// break and the program did not ask for bracketed paste (issue #22); not
    /// attached while the machine is not connected or a failed attach waits
    /// to be retried, so the sheet keeps the text (spaces spec, "Input during
    /// the wait is never lost").
    pub fn paste(&self, text: String) -> PasteOutcome {
        #[cfg(feature = "vt")]
        {
            self.term()
                .as_ref()
                .map_or(PasteOutcome::NotAttached, |term| term.paste(text))
        }
        #[cfg(not(feature = "vt"))]
        {
            let _ = text;
            PasteOutcome::NotAttached
        }
    }

    /// Scrolls the view by rows; up is negative.
    pub fn scroll(&self, rows: i32) {
        #[cfg(feature = "vt")]
        self.send(term::Cmd::Scroll(rows));
        #[cfg(not(feature = "vt"))]
        let _ = rows;
    }

    /// Scrolls local history without sending input to the program.
    pub fn scroll_local(&self, rows: i32) {
        #[cfg(feature = "vt")]
        self.send(term::Cmd::ScrollLocal(rows));
        #[cfg(not(feature = "vt"))]
        let _ = rows;
    }

    pub fn live(&self) {
        #[cfg(feature = "vt")]
        self.send(term::Cmd::Live);
    }

    /// Takes over at the phone's size without typing (a tap while watching).
    pub fn lead(&self) {
        #[cfg(feature = "vt")]
        self.send(term::Cmd::Lead);
    }

    /// Watches at the desk's size, handing it its size back (the chat shows
    /// over the terminal); [`TerminalView::lead`] takes over again.
    pub fn watch(&self) {
        #[cfg(feature = "vt")]
        self.send(term::Cmd::Watch);
    }

    /// A tap on cell (col, row) of the phone's grid: a click for a program
    /// that tracks the mouse, while the phone types (else nothing).
    pub fn click(&self, col: u16, row: u16) {
        #[cfg(feature = "vt")]
        self.send(term::Cmd::Click(col, row));
        #[cfg(not(feature = "vt"))]
        let _ = (col, row);
    }

    /// The phone's own grid size: sent while typing, kept while watching.
    pub fn phone_size(&self, cols: u16, rows: u16) {
        #[cfg(feature = "vt")]
        self.send(term::Cmd::PhoneSize(cols, rows));
        #[cfg(not(feature = "vt"))]
        let _ = (cols, rows);
    }

    pub fn interrupt(&self) {
        #[cfg(feature = "vt")]
        self.send(term::Cmd::Interrupt);
    }

    /// True while a state is queued for, or being handed to, the listener:
    /// a grid the listener holds may already be retired (review 153 F1).
    pub fn state_pending(&self) -> bool {
        #[cfg(feature = "vt")]
        {
            self.pending_between(|| {})
        }
        #[cfg(not(feature = "vt"))]
        {
            false
        }
    }

    /// Detaches; the view sends nothing after this.
    pub fn close(&self) {
        #[cfg(feature = "vt")]
        self.term().take();
    }
}

/// About `len` bytes of an invented agent session for a terminal `cols` wide.
#[uniffi::export]
pub fn synthetic_session(cols: u16, len: u32) -> Vec<u8> {
    synthetic::session(cols, len as usize)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn core_version_matches_the_repository_version_file() {
        assert_eq!(core_version(), include_str!("../../../VERSION").trim());
    }

    #[cfg(not(feature = "vt"))]
    #[test]
    fn without_the_engine_the_terminal_says_so() {
        assert!(matches!(
            TerminalSpike::new(80, 24),
            Err(VtError::Unavailable)
        ));
    }

    // Review 153 F1: a state that is on its way to the listener (queued, or
    // being delivered) is still pending, so a sibling's grid cannot seed a
    // swipe before the listener has cleared it.
    #[cfg(feature = "vt")]
    #[test]
    fn a_state_stays_pending_until_the_listener_has_taken_it() {
        use std::sync::mpsc;
        use std::time::{Duration, Instant};
        struct Held {
            entered: Mutex<mpsc::Sender<()>>,
            release: Mutex<mpsc::Receiver<()>>,
        }
        impl TerminalListener for Held {
            fn on_frame(&self, _: Vec<u8>) {}
            fn on_state(&self, _: TermState) {
                let _ = self.entered.lock().unwrap().send(());
                let _ = self.release.lock().unwrap().recv();
            }
            fn on_interrupt(&self, _: String) {}
        }
        let (entered_tx, entered) = mpsc::channel();
        let (release, release_rx) = mpsc::channel();
        let listener = Arc::new(Held {
            entered: Mutex::new(entered_tx),
            release: Mutex::new(release_rx),
        });
        let (sink, pending) = listener_sink(listener).unwrap();
        let view = TerminalView {
            term: Mutex::new(None),
            keys: Mutex::new(keys_row::KeysRow::default()),
            pending,
        };
        assert!(!view.state_pending());
        let attaching = TermState {
            phase: TermPhase::Attaching,
            cols: 80,
            rows: 24,
        };
        term::TermSink::state(&sink, attaching.clone());
        term::TermSink::state(&sink, attaching);
        assert!(view.state_pending(), "queued");
        entered.recv_timeout(Duration::from_secs(5)).unwrap();
        assert!(view.state_pending(), "being delivered");
        release.send(()).unwrap();
        entered.recv_timeout(Duration::from_secs(5)).unwrap();
        assert!(view.state_pending(), "the second is being delivered");
        release.send(()).unwrap();
        let deadline = Instant::now() + Duration::from_secs(5);
        while view.state_pending() && Instant::now() < deadline {
            std::thread::sleep(Duration::from_millis(5));
        }
        assert!(!view.state_pending(), "both delivered");
        term::TermSink::frame(&sink, vec![0]);
        assert!(!view.state_pending(), "a frame is not a state");
    }

    // Review 182 F3: a listener that dies (a panic in on_frame or on_state)
    // leaves its watch pending for good, so its old grid never seeds a swipe.
    #[cfg(feature = "vt")]
    #[test]
    fn a_dead_listener_leaves_its_watch_pending_for_good() {
        use std::time::{Duration, Instant};
        struct Panics {
            in_state: bool,
        }
        impl TerminalListener for Panics {
            fn on_frame(&self, _: Vec<u8>) {
                assert!(self.in_state, "listener failed in on_frame");
            }
            fn on_state(&self, _: TermState) {
                assert!(!self.in_state, "listener failed in on_state");
            }
            fn on_interrupt(&self, _: String) {}
        }
        let attaching = TermState {
            phase: TermPhase::Attaching,
            cols: 80,
            rows: 24,
        };
        for in_state in [false, true] {
            let (sink, pending) = listener_sink(Arc::new(Panics { in_state })).unwrap();
            let view = TerminalView {
                term: Mutex::new(None),
                keys: Mutex::new(keys_row::KeysRow::default()),
                pending,
            };
            if in_state {
                term::TermSink::state(&sink, attaching.clone());
            } else {
                term::TermSink::frame(&sink, vec![0]);
            }
            let deadline = Instant::now() + Duration::from_secs(5);
            while sink.tx.send(SinkItem::Interrupt(String::new())).is_ok()
                && Instant::now() < deadline
            {
                std::thread::sleep(Duration::from_millis(5));
            }
            assert!(
                sink.tx.send(SinkItem::Interrupt(String::new())).is_err(),
                "the listener thread ended, in_state={in_state}"
            );
            assert!(
                view.state_pending(),
                "right after the failure, in_state={in_state}"
            );
            term::TermSink::state(&sink, attaching.clone());
            term::TermSink::state(&sink, attaching.clone());
            assert!(view.state_pending(), "in_state={in_state}");
        }
    }

    // Review 192 (2): the swipe's two reads can straddle the task's two
    // writes (Attaching counted, then the size handled); it still sees one.
    #[cfg(feature = "vt")]
    #[tokio::test]
    async fn a_swipe_reading_across_the_tasks_two_writes_sees_pending() {
        let (t, mut desk) = term::test_desk::term((80, 24));
        let view = TerminalView {
            term: Mutex::new(Some(t)),
            keys: Mutex::new(keys_row::KeysRow::default()),
            pending: Arc::default(),
        };
        assert!(!view.state_pending());
        desk.publish((120, 40));
        let pending = view.pending.clone();
        let task = || {
            pending.fetch_add(1, std::sync::atomic::Ordering::SeqCst);
            desk.take();
        };
        assert!(view.pending_between(task), "the old grid is not taken");
    }

    #[cfg(feature = "vt")]
    #[test]
    fn the_exported_terminal_reads_back_what_it_was_fed() {
        let t = TerminalSpike::new(20, 3).unwrap();
        t.feed(b"hello\r\nworld".to_vec());
        assert_eq!(t.text().unwrap(), "hello\nworld");
        assert!(t.frame().unwrap().len() > vt::HEADER_LEN);
    }
}
