//! One open terminal on the phone (M2.2, M2.3): attaches through its
//! machine's live connection, feeds the attach stream into a libghostty-vt
//! terminal and hands frames (format in `vt/mod.rs`) to the screen.
//!
//! - The app opens at the phone's size (`lead`, phone check round 2): one
//!   active attach. Watching attaches with `observe: true` and draws the
//!   desk's size; the first key, keys-row key, paste or a tap reattaches at
//!   the phone's size (`herdr_proto::viewer`). Each attach starts a fresh VT.
//! - A `size` event that is not the phone's own reattaches as a watcher.
//! - A flick scrolls the VT's own scrollback on the main screen; a full-screen
//!   program gets it as input instead (`vt/mouse.rs`), so it takes over like a
//!   key.
//! - After an observe attach the size from `terminal.get` is compared with the
//!   size before attaching; a change goes to the diagnostic log.
//! - A reconnect of the machine reattaches the terminal on the new
//!   connection. Dropping the command sender ends the task and detaches.

use std::sync::Arc;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::time::Duration;

use herdr_proto::rpc::{CallError, StreamItem};
use herdr_proto::viewer::{Attached, Mode, Viewer};
use serde_json::json;
use tokio::sync::{OwnedSemaphorePermit, Semaphore, mpsc, watch};
use tokio::time::Instant;

use crate::hub::{Conn, HubCore};
use crate::keys_row::{Key, Mods};
use crate::vt;
pub use crate::{PasteOutcome, TermPhase, TermState};

/// Frames go out at most this often; output in between is coalesced.
const FRAME_GAP: Duration = Duration::from_millis(8);
/// A sibling's frames: nobody looks at it, and its last picture only starts a
/// swipe. Drawing each of five busy panes at every output took 1.6 cores on
/// the test phone.
const SIBLING_GAP: Duration = Duration::from_secs(1);
/// A sibling keeps the short gap this long after an attach's first output: its
/// first paint may come in pieces.
const SIBLING_OPENING: Duration = Duration::from_secs(1);
/// A failed attach is tried again after this long, or on a reconnect.
const RETRY: Duration = Duration::from_secs(3);
/// No size publication carries this sequence: stored, it reads as unhandled.
const NOT_HANDLED: u64 = u64::MAX;

const PLAIN_EXPIRY: Duration = Duration::from_secs(1);
const PLAIN_CAPACITY: usize = 8;

/// A distinct shared identity for every typing attach, even on the same connection.
#[derive(Debug)]
pub(crate) struct Attachment {
    machine: Arc<str>,
    terminal: Arc<str>,
    epoch: u64,
}

type Live = Arc<watch::Sender<Option<Arc<Attachment>>>>;

#[derive(Debug)]
pub(crate) struct Plain {
    text: String,
    enter: bool,
    attachment: Arc<Attachment>,
    activated: Instant,
    _slot: OwnedSemaphorePermit,
}

#[derive(Debug)]
struct ArrowDrag {
    id: u64,
    attachment: Arc<Attachment>,
    first: AtomicBool,
    repeat_generation: AtomicU64,
}

#[derive(Debug)]
struct Repeat {
    drag: Arc<ArrowDrag>,
    generation: u64,
    _slot: OwnedSemaphorePermit,
}

#[derive(Debug)]
pub(crate) struct Arrow {
    attachment: Arc<Attachment>,
    key: Key,
    mods: Mods,
    repeat: Option<Repeat>,
}

fn is_current(
    live: &Live,
    conns: &watch::Receiver<Option<Conn>>,
    attachment: &Arc<Attachment>,
) -> bool {
    live.borrow()
        .as_ref()
        .is_some_and(|current| Arc::ptr_eq(current, attachment))
        && conns
            .borrow()
            .as_ref()
            .is_some_and(|conn| conn.epoch == attachment.epoch && !conn.client.is_ended())
}

/// What the screen asks of the open terminal.
#[derive(Debug)]
pub(crate) enum Cmd {
    /// Engine defaults, applied locally and retained across reattachments.
    Theme(crate::TerminalTheme),
    /// A key press, typed or from the keys row, with its modifiers.
    Key(Key, Mods),
    Plain(Plain),
    Arrow(Arrow),
    /// Compose text, pasted without Enter.
    Paste(String),
    /// Scroll the view by rows; up is negative.
    Scroll(i32),
    /// Scroll the local history without giving the program any input.
    ScrollLocal(i32),
    /// Back to the bottom.
    Live,
    /// Take over at the phone's size without typing (a tap while watching,
    /// or the terminal shown again after the chat).
    Lead,
    /// Watch at the desk's size: the chat shows over the terminal.
    Watch,
    /// A tap on cell (col, row) of the phone's grid: a click for a program
    /// tracking the mouse, only while typing (watching draws the desk's size).
    Click(u16, u16),
    /// The phone's own grid size changed (keyboard shown or hidden).
    PhoneSize(u16, u16),
    /// `terminal.interrupt`; the report comes back through the sink.
    Interrupt,
}

/// Shared command seam: retain a theme only when the engine accepted it.
pub(crate) fn update_theme(
    retained: &mut Option<crate::TerminalTheme>,
    dirty: &mut bool,
    theme: crate::TerminalTheme,
    apply: impl FnOnce(&crate::TerminalTheme) -> Result<(), vt::Failure>,
) -> Result<(), vt::Failure> {
    apply(&theme)?;
    *retained = Some(theme);
    *dirty = true;
    Ok(())
}

/// Where frames, states and interrupt reports go, in order, from the task.
pub(crate) trait TermSink: Send + Sync + 'static {
    fn frame(&self, bytes: Vec<u8>);
    fn state(&self, state: TermState);
    fn interrupted(&self, report: String);
}

/// How a terminal is opened.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Role {
    /// The shown pane, opened (and reopened after a reconnect) at the phone's size.
    Lead,
    /// The shown pane, watching at the desk's size until the person types.
    Watch,
    /// A sibling watch of another pane in the open tab (live-sibling-panes).
    Sibling,
}

/// Opens `address` on `machine`. The terminal stays open until the returned
/// handle is dropped.
#[allow(clippy::too_many_arguments)]
pub(crate) fn spawn(
    hub: &Arc<HubCore>,
    machine: &str,
    address: &str,
    phone: (u16, u16),
    role: Role,
    sink: Arc<dyn TermSink>,
    bracketed: Arc<AtomicBool>,
    theme: Option<crate::TerminalTheme>,
) -> Term {
    let (tx, rx) = mpsc::unbounded_channel();
    let conns = hub.connection(machine);
    let paused = Arc::<AtomicBool>::default();
    let live = Arc::new(watch::channel(None).0);
    let handled = Arc::<AtomicU64>::default();
    let task = Task {
        hub: hub.clone(),
        conns: conns.clone(),
        machine: machine.into(),
        address: address.into(),
        live: live.clone(),
        phone,
        lead: role == Role::Lead,
        observer: role == Role::Sibling,
        cmds: rx,
        sink,
        bracketed: bracketed.clone(),
        paused: paused.clone(),
        handled: handled.clone(),
        size: (0, 0),
        theme,
    };
    hub.runtime().spawn(task.run());
    Term {
        cmds: tx,
        live,
        plain_slots: Arc::new(Semaphore::new(PLAIN_CAPACITY)),
        repeat_slot: Arc::new(Semaphore::new(1)),
        next_drag: 0,
        drag: None,
        conns,
        paused,
        bracketed,
        handled,
    }
}

/// The screen's handle on an open terminal: its commands go to the task.
/// Dropping it ends the task and detaches.
///
/// The handle exists as soon as the terminal is opened, connected or not, and
/// the task drops input while it has no attach to give it to. So compose text
/// is taken only while the task can deliver it (spaces spec, "Input during
/// the wait is never lost"): the machine is connected and the task is
/// attaching or attached, not waiting out a failed attach or an ended
/// terminal. Text taken while it attaches waits in the queue for the attach.
pub(crate) struct Term {
    cmds: mpsc::UnboundedSender<Cmd>,
    live: Live,
    plain_slots: Arc<Semaphore>,
    repeat_slot: Arc<Semaphore>,
    next_drag: u64,
    drag: Option<Arc<ArrowDrag>>,
    conns: watch::Receiver<Option<Conn>>,
    /// Set by the task while it waits after a failed attach or an ended terminal.
    paused: Arc<AtomicBool>,
    bracketed: Arc<AtomicBool>,
    /// The size publication the task has handled last (reviews 182 F1, 192).
    handled: Arc<AtomicU64>,
}

impl Drop for Term {
    fn drop(&mut self) {
        self.live.send_replace(None);
    }
}

impl Term {
    /// Whether the hub has published sizes the task has not handled yet, or
    /// there is no live connection to tell (review 192: the publication's
    /// sequence, not its sizes, so a same-size replacement counts too).
    pub(crate) fn size_unhandled(&self) -> bool {
        let published = self
            .conns
            .borrow()
            .as_ref()
            .filter(|c| !c.client.is_ended())
            .map(|c| c.sizes.borrow().seq);
        published.is_none_or(|seq| seq != self.handled.load(Ordering::SeqCst))
    }

    pub(crate) fn send(&self, cmd: Cmd) -> Result<(), mpsc::error::SendError<Cmd>> {
        if matches!(cmd, Cmd::Watch) {
            self.live.send_replace(None);
        }
        self.cmds.send(cmd)
    }

    pub(crate) fn typing_attachment(&self) -> Option<Arc<Attachment>> {
        let attachment = self.live.borrow().clone()?;
        is_current(&self.live, &self.conns, &attachment).then_some(attachment)
    }

    pub(crate) fn type_plain(
        &self,
        attachment: Arc<Attachment>,
        text: String,
        enter: bool,
        activated: Instant,
    ) {
        let Ok(slot) = self.plain_slots.clone().try_acquire_owned() else {
            return;
        };
        let _ = self.send(Cmd::Plain(Plain {
            text,
            enter,
            attachment,
            activated,
            _slot: slot,
        }));
    }

    pub(crate) fn begin_arrows(&mut self) -> Option<u64> {
        if let Some(old) = &self.drag {
            self.end_arrows(old.id);
        }
        let attachment = self.typing_attachment()?;
        self.next_drag += 1;
        self.drag = Some(Arc::new(ArrowDrag {
            id: self.next_drag,
            attachment,
            first: AtomicBool::new(true),
            repeat_generation: AtomicU64::new(0),
        }));
        Some(self.next_drag)
    }

    pub(crate) fn arrow(
        &self,
        id: u64,
        key: Key,
        repeating: bool,
        take_mods: impl FnOnce() -> Mods,
    ) -> bool {
        let Some(drag) = self.drag.as_ref().filter(|drag| drag.id == id) else {
            return false;
        };
        if !is_current(&self.live, &self.conns, &drag.attachment) {
            return false;
        }
        let repeat = if repeating {
            if drag.first.load(Ordering::Acquire) {
                return true;
            }
            // Keep the slot occupied all the way through transport handoff.
            let Ok(slot) = self.repeat_slot.clone().try_acquire_owned() else {
                return true;
            };
            Some(Repeat {
                generation: drag.repeat_generation.load(Ordering::Acquire),
                drag: drag.clone(),
                _slot: slot,
            })
        } else {
            None
        };
        let mods = if !repeating && drag.first.swap(false, Ordering::AcqRel) {
            take_mods()
        } else {
            Mods::default()
        };
        self.send(Cmd::Arrow(Arrow {
            attachment: drag.attachment.clone(),
            key,
            mods,
            repeat,
        }))
        .is_ok()
    }

    pub(crate) fn cancel_arrow_repeat(&self, id: u64) {
        if let Some(drag) = self.drag.as_ref().filter(|drag| drag.id == id) {
            drag.repeat_generation.fetch_add(1, Ordering::AcqRel);
        }
    }

    pub(crate) fn end_arrows(&mut self, id: u64) {
        if self.drag.as_ref().is_some_and(|drag| drag.id == id) {
            self.cancel_arrow_repeat(id);
            self.drag = None;
        }
    }

    /// Whether input sent now reaches an attach (see [`Term`]).
    fn takes_input(&self) -> bool {
        !self.paused.load(Ordering::Acquire)
            && !self.cmds.is_closed()
            && self
                .conns
                .borrow()
                .as_ref()
                .is_some_and(|c| !c.client.is_ended())
    }

    /// Compose text, pasted without Enter: not attached when the terminal
    /// cannot take it now, else refused when a line break would run as Enter.
    pub(crate) fn paste(&self, text: String) -> PasteOutcome {
        if !self.takes_input() {
            return PasteOutcome::NotAttached;
        }
        if !self.bracketed.load(Ordering::Relaxed) && text.contains(['\n', '\r']) {
            return PasteOutcome::Refused;
        }
        match self.cmds.send(Cmd::Paste(text)) {
            Ok(()) => PasteOutcome::Sent,
            Err(_) => PasteOutcome::NotAttached,
        }
    }
}

/// How one attach ended.
enum Over {
    /// The screen closed the terminal.
    Closed,
    /// The connection went away or changed: wait for the next one.
    Lost,
    /// The terminal ended or the attach failed: wait for a reconnect or retry.
    Pause,
}

struct Task {
    theme: Option<crate::TerminalTheme>,
    hub: Arc<HubCore>,
    conns: watch::Receiver<Option<Conn>>,
    machine: Arc<str>,
    address: Arc<str>,
    live: Live,
    phone: (u16, u16),
    /// Open (and reopen after a reconnect) at the phone's size, not watching.
    lead: bool,
    /// A sibling watch of another pane in the open tab, never the shown pane.
    observer: bool,
    cmds: mpsc::UnboundedReceiver<Cmd>,
    sink: Arc<dyn TermSink>,
    /// The program's bracketed paste mode, as of the last output: the view
    /// refuses compose text with a line break without it.
    bracketed: Arc<AtomicBool>,
    /// Failed or ended: input is not taken until the next attach (see [`Term`]).
    paused: Arc<AtomicBool>,
    /// The size publication handled last, shared with [`Term::size_unhandled`].
    handled: Arc<AtomicU64>,
    /// The size of the last frames, for states that do not change it.
    size: (u16, u16),
}

impl Task {
    fn state(&mut self, phase: TermPhase, size: Option<(u16, u16)>) {
        if let Some(size) = size {
            self.size = size;
        }
        // Before the screen hears of it: a failed or ended attach is always
        // followed by a pause, which drops input until the next attach.
        let paused = matches!(phase, TermPhase::Failed { .. } | TermPhase::Ended { .. });
        self.paused.store(paused, Ordering::Release);
        self.sink.state(TermState {
            phase,
            cols: self.size.0,
            rows: self.size.1,
        });
    }

    async fn run(mut self) {
        loop {
            let Some(conn) = self.wait_for_connection().await else {
                return;
            };
            self.state(TermPhase::Attaching, None);
            let (before, before_seq, before_at) = {
                let sizes = conn.sizes.borrow();
                (
                    sizes.get(self.address.as_ref()).copied(),
                    sizes.seq,
                    sizes.changed_at(self.address.as_ref()),
                )
            };
            let mode = if self.lead {
                Mode::Typing
            } else {
                Mode::Watching
            };
            let opened = if self.observer {
                Viewer::glance(&conn.client, &self.address, self.phone).await
            } else {
                Viewer::open(&conn.client, &self.address, self.phone, mode).await
            };
            let over = match opened {
                Ok((viewer, attached)) => {
                    self.check_observe_size(&conn, before, &attached);
                    self.attached(&conn, viewer, attached, before, before_seq, before_at)
                        .await
                }
                Err(e) => {
                    self.state(
                        TermPhase::Failed {
                            detail: e.to_string(),
                        },
                        None,
                    );
                    Over::Pause
                }
            };
            self.live.send_replace(None);
            match over {
                Over::Closed => return,
                Over::Lost => {}
                Over::Pause => {
                    if !self.pause(conn.epoch).await {
                        return;
                    }
                }
            }
        }
    }

    /// The current connection, waiting for one; None when the screen closed.
    async fn wait_for_connection(&mut self) -> Option<Conn> {
        let mut said = false;
        loop {
            if let Some(conn) = self.conns.borrow_and_update().clone() {
                return Some(conn);
            }
            if !said {
                self.state(TermPhase::Waiting, None);
                said = true;
            }
            tokio::select! {
                changed = self.conns.changed() => {
                    if changed.is_err() {
                        return None;
                    }
                }
                cmd = self.cmds.recv() => match cmd {
                    None => return None,
                    // Keep local size and theme choices while the connection is absent.
                    Some(Cmd::PhoneSize(c, r)) if c > 0 && r > 0 => self.phone = (c, r),
                    Some(Cmd::Theme(theme)) => self.theme = Some(theme),
                    Some(_) => {}
                },
            }
        }
    }

    /// Waits for a reconnect or the retry delay; false when the screen closed.
    async fn pause(&mut self, epoch: u64) -> bool {
        let until = Instant::now() + RETRY;
        loop {
            tokio::select! {
                _ = tokio::time::sleep_until(until) => return true,
                changed = self.conns.changed() => {
                    if changed.is_err() {
                        return false;
                    }
                    if self.conns.borrow().as_ref().map(|c| c.epoch) != Some(epoch) {
                        return true;
                    }
                }
                cmd = self.cmds.recv() => match cmd {
                    None => return false,
                    Some(Cmd::PhoneSize(c, r)) if c > 0 && r > 0 => self.phone = (c, r),
                    Some(Cmd::Theme(theme)) => self.theme = Some(theme),
                    Some(_) => {}
                },
            }
        }
    }

    /// "Core behaviour drift" (terminal-view spec): an observe attach must not
    /// change the terminal's size.
    fn check_observe_size(&self, conn: &Conn, before: Option<(u16, u16)>, attached: &Attached) {
        let Some(before) = before else { return };
        let (client, address, hub) = (conn.client.clone(), self.address.clone(), self.hub.clone());
        let mode = attached.mode;
        self.hub.runtime().spawn(async move {
            if mode != Mode::Watching {
                return;
            }
            let Ok(t) = client
                .call("terminal.get", json!({"terminal": address.as_ref()}))
                .await
            else {
                return;
            };
            let dim = |k: &str| t[k].as_u64().and_then(|n| u16::try_from(n).ok());
            if let (Some(c), Some(r)) = (dim("cols"), dim("rows"))
                && (c, r) != before
            {
                hub.note(&format!(
                    "desk size changed on observe attach: {}x{} -> {c}x{r}",
                    before.0, before.1
                ));
            }
        });
    }

    fn fresh_vt(&mut self, epoch: u64, attached: &Attached) -> Option<vt::Terminal> {
        self.bracketed.store(false, Ordering::Relaxed);
        match vt::Terminal::new(attached.cols, attached.rows) {
            Ok(mut t) => {
                if let Some(theme) = &self.theme
                    && let Err(e) = t.set_theme(theme.fg, theme.bg, &theme.ansi)
                {
                    self.state(
                        TermPhase::Failed {
                            detail: e.to_string(),
                        },
                        None,
                    );
                    return None;
                }
                let phase = match attached.mode {
                    Mode::Watching => TermPhase::Watching,
                    Mode::Typing => TermPhase::Typing,
                };
                if attached.mode == Mode::Typing {
                    self.live.send_replace(Some(Arc::new(Attachment {
                        machine: self.machine.clone(),
                        terminal: self.address.clone(),
                        epoch,
                    })));
                }
                self.state(phase, Some((attached.cols, attached.rows)));
                Some(t)
            }
            Err(e) => {
                self.state(
                    TermPhase::Failed {
                        detail: e.to_string(),
                    },
                    None,
                );
                None
            }
        }
    }

    /// Runs one attach. `seen` is the size the event stream reported when the
    /// attach was asked for: a size reported since then (even before the
    /// attach reply) is applied, so a resize during the attach is not lost.
    /// `seen_at` is the publication that last changed it (review 208).
    async fn attached(
        &mut self,
        conn: &Conn,
        mut viewer: Viewer,
        attached: Attached,
        mut seen: Option<(u16, u16)>,
        seen_seq: u64,
        mut seen_at: u64,
    ) -> Over {
        let Some(mut vt) = self.fresh_vt(conn.epoch, &attached) else {
            return Over::Pause;
        };
        let mut sizes = conn.sizes.clone();
        // A sibling's grid seeds a swipe only once it is the published size: an
        // attach answered at another grid stays unhandled, even when data and a
        // frame come before the first pass below (review 198 B1).
        let ready = !self.observer
            || attached.mode != Mode::Watching
            || seen.is_none_or(|s| s == (attached.cols, attached.rows));
        let first = if ready { seen_seq } else { NOT_HANDLED };
        self.handled.store(first, Ordering::SeqCst);
        // The publication of this terminal's size that the desk answered with
        // another grid: not asked again until a later publication changes
        // this terminal's size, even to the same size (review 208 B1).
        let mut refused: Option<u64> = None;
        // Look at the current size once at the start, whatever was marked seen.
        sizes.mark_changed();
        // A closed sizes channel answers changed() at once, forever: stop
        // watching it then, or this loop never goes idle.
        let mut sizes_open = true;
        let mut dirty = false;
        let mut next_frame = Instant::now();
        let mut painted: Option<Instant> = None;
        loop {
            tokio::select! {
                item = viewer.recv() => match item {
                    StreamItem::Data(d) => {
                        vt.write(&d);
                        painted.get_or_insert_with(Instant::now);
                        self.bracketed.store(vt.bracketed_paste(), Ordering::Relaxed);
                        dirty = true;
                    }
                    StreamItem::Closed(_) => {
                        self.live.send_replace(None);
                        self.flush(&mut vt, &mut dirty);
                        self.state(TermPhase::Ended { reason: "The terminal closed".into() }, None);
                        return Over::Pause;
                    }
                    StreamItem::Lost => {
                        // The connection ended, or a reattach failed.
                        if conn.client.is_ended() {
                            return Over::Lost;
                        }
                        self.state(TermPhase::Failed { detail: "The attach ended".into() }, None);
                        return Over::Pause;
                    }
                },
                changed = self.conns.changed() => {
                    if changed.is_err() {
                        return Over::Closed;
                    }
                    if self.conns.borrow().as_ref().map(|c| c.epoch) != Some(conn.epoch) {
                        return Over::Lost;
                    }
                }
                changed = sizes.changed(), if sizes_open => {
                    if changed.is_err() {
                        sizes_open = false;
                        continue;
                    }
                    let (size, seq, at) = {
                        let sizes = sizes.borrow_and_update();
                        (
                            sizes.get(self.address.as_ref()).copied(),
                            sizes.seq,
                            sizes.changed_at(self.address.as_ref()),
                        )
                    };
                    // A watching sibling's grid is the desk's: compare with it, not with the
                    // size seen when asking, which the attach reply may differ from (review 192).
                    let watching = self.observer && viewer.mode() == Mode::Watching;
                    let same = if watching { size.is_none_or(|s| s == viewer.size()) } else { size == seen };
                    if same {
                        // Nothing to do for this terminal. A size that went missing stays
                        // unhandled: its grid is not the desk's any more. So does one that
                        // came and went between two reads (review 208 B2).
                        if size.is_some() || (seen.is_none() && at == seen_at) {
                            self.handled.store(seq, Ordering::SeqCst);
                        }
                        if size.is_some() {
                            // Seen, so its going missing later is a change (review 198 B2).
                            seen = size;
                            seen_at = at;
                            refused = None;
                        }
                        continue;
                    }
                    if watching && refused == Some(at) {
                        // A publication about another terminal: the desk already
                        // answered this size with another grid, which stays
                        // unhandled without a reattach each time (review 198 B1).
                        continue;
                    }
                    seen = size;
                    seen_at = at;
                    if let Some((c, r)) = size {
                        let before = (c, r);
                        if !viewer.attachment_sizes().any(|size| size == before) {
                            self.live.send_replace(None);
                        }
                        if watching {
                            // A sibling's old grid stops being ready when its stream is
                            // retired; the shown pane keeps its lifecycle (review 148).
                            self.state(TermPhase::Attaching, None);
                        } else {
                            self.handled.store(seq, Ordering::SeqCst);
                        }
                        match viewer.size_changed(c, r).await {
                            Ok(Some(a)) => {
                                self.check_observe_size(conn, Some(before), &a);
                                let Some(t) = self.fresh_vt(conn.epoch, &a) else { return Over::Pause };
                                vt = t;
                                dirty = false;
                                painted = None;
                                next_frame = Instant::now();
                                // A sibling's publication is handled once the reply gives
                                // its grid, after the Attaching above and the new grid's
                                // state are counted, so the swipe sees one or the other
                                // (reviews 182 F1, 198 B1).
                                if watching {
                                    if (a.cols, a.rows) == before {
                                        refused = None;
                                        self.handled.store(seq, Ordering::SeqCst);
                                    } else {
                                        refused = Some(at);
                                    }
                                }
                            }
                            // Not for a watching sibling, whose grid differs here and which
                            // never resizes for the phone: left unhandled if it ever is.
                            Ok(None) => {}
                            Err(e) => return self.failed(e),
                        }
                    }
                }
                cmd = self.cmds.recv() => {
                    let Some(cmd) = cmd else { return Over::Closed };
                    match cmd {
                        Cmd::Theme(theme) => {
                            if let Err(e) = update_theme(&mut self.theme, &mut dirty, theme, |theme| {
                                vt.set_theme(theme.fg, theme.bg, &theme.ansi)
                            }) {
                                // The palette failed before any defaults changed: keep
                                // showing and retaining the previous theme, including on
                                // reattach. Leave an existing pending redraw intact.
                                self.hub.note(&format!("terminal theme unchanged: {e}"));
                            }
                        }
                        Cmd::Key(key, mods) => {
                            let bytes = vt.encode_key(key, mods);
                            if let Err(over) = self.input(conn.epoch, &mut viewer, &mut vt, &mut dirty, &bytes).await {
                                return over;
                            }
                        }
                        Cmd::Plain(plain) => {
                            if self.deliver_plain(&viewer, &mut vt, &sizes, seen, plain).await {
                                vt.scroll_to_live();
                                dirty = true;
                            }
                        }
                        Cmd::Arrow(arrow) => {
                            let guard = self.typing_guard(&viewer, &sizes, seen, arrow.attachment);
                            // Hold the permit on this task until the result. The writer
                            // also checks the repeat generation immediately before handoff.
                            let condition = arrow.repeat.as_ref().map(|repeat| (repeat.drag.clone(), repeat.generation));
                            let current = move || guard() && condition.as_ref().is_none_or(|(drag, generation)|
                                drag.repeat_generation.load(Ordering::Acquire) == *generation);
                            if current() {
                                let bytes = vt.encode_key(arrow.key, arrow.mods);
                                if !bytes.is_empty() && viewer.write_current(&bytes, current).await {
                                    vt.scroll_to_live();
                                    dirty = true;
                                }
                            }
                        }
                        // Refused (nothing typed) when a line break would run as Enter;
                        // the view already said so when the mode was off then.
                        Cmd::Paste(text) => {
                            if let Some(bytes) = vt::keys::paste_bytes(&text, vt.bracketed_paste())
                                && let Err(over) = self.input(conn.epoch, &mut viewer, &mut vt, &mut dirty, &bytes).await
                            {
                                return over;
                            }
                        }
                        // A full-screen program scrolls itself, as on the desk; the
                        // main screen scrolls the phone's own scrollback.
                        Cmd::Scroll(rows) | Cmd::ScrollLocal(rows) => match if matches!(cmd, Cmd::Scroll(_)) {
                            vt.program_scroll(rows)
                        } else {
                            None
                        } {
                            Some(bytes) => {
                                if let Err(over) = self.input(conn.epoch, &mut viewer, &mut vt, &mut dirty, &bytes).await {
                                    return over;
                                }
                            }
                            None => {
                                vt.scroll(rows);
                                dirty = true;
                            }
                        },
                        Cmd::Live => {
                            vt.scroll_to_live();
                            dirty = true;
                        }
                        Cmd::Click(col, row) if viewer.mode() == Mode::Typing => {
                            if let Some(bytes) = vt.program_click(col, row)
                                && let Err(over) = self.input(conn.epoch, &mut viewer, &mut vt, &mut dirty, &bytes).await
                            {
                                return over;
                            }
                        }
                        Cmd::Click(..) => {}
                        // A sibling only observes, whoever holds its handle (review 153 F2).
                        // A sibling watch is observe-only (review 153 F2, 182 F1).
                        Cmd::Lead | Cmd::Watch | Cmd::Interrupt if self.observer => {}
                        Cmd::Lead | Cmd::Watch => {
                            // A reattach after a reconnect keeps the choice.
                            self.lead = matches!(cmd, Cmd::Lead);
                            if !self.lead {
                                self.live.send_replace(None);
                            }
                            let r = if self.lead { viewer.lead().await } else { viewer.step_back().await };
                            match r {
                                Ok(Some(a)) => {
                                    let Some(t) = self.fresh_vt(conn.epoch, &a) else {
                                        return Over::Pause;
                                    };
                                    vt = t;
                                    dirty = false;
                                }
                                Ok(None) => {}
                                Err(e) => return self.failed(e),
                            }
                        }
                        Cmd::PhoneSize(c, r) => {
                            if c > 0 && r > 0 {
                                self.phone = (c, r);
                            }
                            if viewer.resize_phone(c, r) && vt.resize(c, r).is_ok() {
                                self.state(TermPhase::Typing, Some((c, r)));
                                dirty = true;
                            }
                        }
                        Cmd::Interrupt => self.interrupt(conn),
                    }
                }
                _ = tokio::time::sleep_until(next_frame), if dirty => {
                    self.flush(&mut vt, &mut dirty);
                    let now = Instant::now();
                    let hidden =
                        self.observer && painted.is_some_and(|p| now >= p + SIBLING_OPENING);
                    next_frame = now + if hidden { SIBLING_GAP } else { FRAME_GAP };
                }
            }
        }
    }

    fn flush(&self, vt: &mut vt::Terminal, dirty: &mut bool) {
        if !*dirty {
            return;
        }
        *dirty = false;
        if let Ok(frame) = vt.frame() {
            self.sink.frame(frame);
        }
    }

    fn typing_guard(
        &self,
        viewer: &Viewer,
        sizes: &watch::Receiver<crate::hub::Sizes>,
        seen: Option<(u16, u16)>,
        attachment: Arc<Attachment>,
    ) -> impl Fn() -> bool + Clone + Send + Sync + 'static + use<> {
        let compatible: Arc<[_]> = viewer.attachment_sizes().collect();
        let conns = self.conns.clone();
        let live = self.live.clone();
        let sizes = sizes.clone();
        let same_target = attachment.machine == self.machine && attachment.terminal == self.address;
        move || {
            same_target
                && is_current(&live, &conns, &attachment)
                && sizes
                    .borrow()
                    .get(attachment.terminal.as_ref())
                    .is_none_or(|size| Some(*size) == seen || compatible.contains(size))
        }
    }

    async fn deliver_plain(
        &self,
        viewer: &Viewer,
        vt: &mut vt::Terminal,
        sizes: &watch::Receiver<crate::hub::Sizes>,
        seen: Option<(u16, u16)>,
        plain: Plain,
    ) -> bool {
        let guard = self.typing_guard(viewer, sizes, seen, plain.attachment);
        let deadline = plain.activated + PLAIN_EXPIRY;
        let current = move || Instant::now() < deadline && guard();
        let mut wrote = false;
        for key in plain
            .text
            .chars()
            .map(Key::Char)
            .chain(plain.enter.then_some(Key::Enter))
        {
            if !current() {
                break;
            }
            let bytes = vt.encode_key(key, Mods::default());
            if bytes.is_empty() || !viewer.write_current(&bytes, current.clone()).await {
                break;
            }
            wrote = true;
        }
        wrote
    }

    /// Typed input: back to the bottom, then through the viewer, which
    /// reattaches at the phone's size on the first input.
    async fn input(
        &mut self,
        epoch: u64,
        viewer: &mut Viewer,
        vt: &mut vt::Terminal,
        dirty: &mut bool,
        bytes: &[u8],
    ) -> Result<(), Over> {
        if bytes.is_empty() || self.observer {
            return Ok(());
        }
        vt.scroll_to_live();
        *dirty = true;
        match viewer.input(bytes).await {
            Ok(Some(a)) => {
                let Some(t) = self.fresh_vt(epoch, &a) else {
                    return Err(Over::Pause);
                };
                *vt = t;
                *dirty = false;
                Ok(())
            }
            Ok(None) => Ok(()),
            Err(e) => Err(self.failed(e)),
        }
    }

    fn failed(&mut self, e: CallError) -> Over {
        self.live.send_replace(None);
        self.state(
            TermPhase::Failed {
                detail: e.to_string(),
            },
            None,
        );
        Over::Pause
    }

    fn interrupt(&self, conn: &Conn) {
        let (client, address, sink) =
            (conn.client.clone(), self.address.clone(), self.sink.clone());
        self.hub.runtime().spawn(async move {
            let r = client
                .call("terminal.interrupt", json!({"terminal": address.as_ref()}))
                .await;
            sink.interrupted(interrupt_report(r));
        });
    }
}

/// What the screen shows after an interrupt (terminal-input spec,
/// "Interrupt from the keys row").
fn interrupt_report(r: Result<serde_json::Value, CallError>) -> String {
    match r {
        Ok(v) => match v["outcome"].as_str() {
            Some("stopped") => "Stopped".into(),
            Some("exited") => "The program exited".into(),
            Some("still_working") => "Still working".into(),
            _ => match v["key"].as_str() {
                Some(key) => format!("Sent {key}, outcome unknown"),
                None => "Outcome unknown".into(),
            },
        },
        Err(CallError::OutcomeUnknown) => "Outcome unknown".into(),
        Err(e) => format!("Interrupt failed: {e}"),
    }
}

/// A connected [`Term`] without a task: the test plays the hub (publishing
/// sizes, replacing the connection) and the task (taking what is published).
#[cfg(test)]
pub(crate) mod test_desk {
    use super::*;
    use std::collections::HashMap;

    pub(crate) struct TestDesk {
        sizes: watch::Sender<crate::hub::Sizes>,
        conns: watch::Sender<Option<Conn>>,
        handled: Arc<AtomicU64>,
        client: herdr_proto::rpc::Client,
        epoch: u64,
        size: (u16, u16),
        _desks: Vec<tokio::io::DuplexStream>,
    }

    fn sized(size: (u16, u16)) -> crate::hub::Sizes {
        Arc::new(crate::hub::Published::new(HashMap::from([(
            "t3".to_owned(),
            size,
        )])))
    }

    fn client(desks: &mut Vec<tokio::io::DuplexStream>) -> herdr_proto::rpc::Client {
        let (app, desk) = tokio::io::duplex(64);
        desks.push(desk);
        let (r, w) = tokio::io::split(app);
        herdr_proto::rpc::Client::start(r, w)
    }

    /// Connected at `size`, which the task has handled.
    pub(crate) fn term(size: (u16, u16)) -> (Term, TestDesk) {
        let mut desks = Vec::new();
        let client = client(&mut desks);
        let (sizes_tx, sizes) = watch::channel(sized(size));
        let handled = Arc::new(AtomicU64::new(sizes.borrow().seq));
        let (conns_tx, conns) = watch::channel(Some(Conn {
            epoch: 1,
            serial: crate::hub::next_serial(),
            client: client.clone(),
            sizes,
            git: Default::default(),
        }));
        let (cmds, _rx) = mpsc::unbounded_channel();
        let term = Term {
            cmds,
            live: Arc::new(watch::channel(None).0),
            plain_slots: Arc::new(Semaphore::new(PLAIN_CAPACITY)),
            repeat_slot: Arc::new(Semaphore::new(1)),
            next_drag: 0,
            drag: None,
            conns,
            paused: Arc::default(),
            bracketed: Arc::default(),
            handled: handled.clone(),
        };
        let desk = TestDesk {
            sizes: sizes_tx,
            conns: conns_tx,
            handled,
            client,
            epoch: 1,
            size,
            _desks: desks,
        };
        (term, desk)
    }

    impl TestDesk {
        /// The hub publishes a new desk size.
        pub(crate) fn publish(&mut self, size: (u16, u16)) {
            self.size = size;
            self.sizes.send(sized(size)).unwrap();
        }

        /// The task handles what is published now.
        pub(crate) fn take(&self) {
            let seq = self
                .conns
                .borrow()
                .as_ref()
                .map_or(0, |c| c.sizes.borrow().seq);
            self.handled.store(seq, Ordering::SeqCst);
        }

        /// A reconnect: a new connection with the same sizes.
        pub(crate) fn replace(&mut self) {
            self.client = client(&mut self._desks);
            let (sizes_tx, sizes) = watch::channel(sized(self.size));
            self.sizes = sizes_tx;
            self.epoch += 1;
            self.conns.send_replace(Some(Conn {
                epoch: self.epoch,
                serial: crate::hub::next_serial(),
                client: self.client.clone(),
                sizes,
                git: Default::default(),
            }));
        }

        /// The hub withdraws the connection.
        pub(crate) fn withdraw(&self) {
            self.conns.send_replace(None);
        }

        /// The connection's client ends; the hub has not withdrawn it yet.
        pub(crate) async fn end_client(&self) {
            self.client.close();
            while !self.client.is_ended() {
                tokio::task::yield_now().await;
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    // Review 182 F1: a size the hub has published and the task has not yet
    // handled keeps a sibling's old grid from seeding a swipe.
    #[tokio::test]
    async fn a_published_size_is_unhandled_until_the_task_takes_it() {
        let (term, mut desk) = test_desk::term((80, 24));
        assert!(!term.size_unhandled());
        desk.publish((120, 40));
        assert!(term.size_unhandled(), "published, not yet handled");
        desk.take();
        assert!(!term.size_unhandled());
        desk.withdraw();
        assert!(term.size_unhandled(), "no connection: fails closed");
    }

    // Review 192 (2): a replacement connection at the same size is a new
    // publication; the old attach's grid is not handled for it.
    #[tokio::test]
    async fn a_same_size_replacement_connection_is_unhandled_until_taken() {
        let (term, mut desk) = test_desk::term((80, 24));
        desk.replace();
        assert!(term.size_unhandled(), "same size, new connection");
        desk.take();
        assert!(!term.size_unhandled());
    }

    // Review 192 (2): a connection whose client has ended, before the hub
    // withdraws it, fails closed too.
    #[tokio::test]
    async fn an_ended_client_is_unhandled_before_its_withdrawal() {
        let (term, desk) = test_desk::term((80, 24));
        desk.end_client().await;
        assert!(term.size_unhandled());
    }
}
