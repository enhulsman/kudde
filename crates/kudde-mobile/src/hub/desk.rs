//! The desk snapshot records, independent of the connection.
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct DeskView {
    pub spaces: Vec<DeskSpaceView>,
    pub loose: Vec<String>,
    pub note: Option<DeskNoteView>,
}
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct DeskSpaceView {
    pub id: String,
    pub name: String,
    pub unreadable_tabs: u32,
    pub tabs: Vec<DeskTabView>,
    /// The name the space was given; "" when it is called after its folder.
    #[uniffi(default = "")]
    pub own_name: String,
    /// A rename can find this space: offer Rename only when true (false for a
    /// layout not read on this connection).
    #[uniffi(default = false)]
    pub renamable: bool,
}
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct DeskTabView {
    pub id: String,
    pub name: String,
    pub cells: Vec<DeskCellView>,
    /// The name the tab was given; "" when it is called by its number.
    #[uniffi(default = "")]
    pub own_name: String,
    /// A rename can find this tab: offer Rename only when true (false for a
    /// layout not read on this connection).
    #[uniffi(default = false)]
    pub renamable: bool,
}
#[derive(Clone, Debug, PartialEq, uniffi::Record)]
pub struct DeskCellView {
    pub pane: DeskPaneView,
    pub x: f32,
    pub y: f32,
    pub w: f32,
    pub h: f32,
    /// The pane's id, for a rename; None: it cannot be renamed (no id, one
    /// another pane holds too, or a layout not read on this connection).
    #[uniffi(default = None)]
    pub pane_id: Option<String>,
    /// The pane's name as the desk holds it, neither cleaned nor cut (the
    /// rename dialog starts from it; names shown are cleaned elsewhere); None
    /// when it has none of its own.
    #[uniffi(default = None)]
    pub title: Option<String>,
}
#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum DeskPaneView {
    Terminal { address: String },
    Placeholder { label: String },
    Vacant,
}
#[derive(Clone, Debug, PartialEq, uniffi::Enum)]
pub enum DeskNoteView {
    NoDocument,
    Unreadable,
}

use std::collections::BTreeSet;

use herdr_proto::layout::{self, Desk, DeskNote, DeskPane, Layout};
use serde_json::Value;

// Counts placement checks while a snapshot is built, for the regression test.
#[cfg(test)]
thread_local! {
    pub(super) static PLACEMENT_WORK: std::cell::Cell<usize> = const { std::cell::Cell::new(0) };
}

/// Every terminal the document gives a pane, in any tab, including tabs the
/// phone cannot draw; None when the document could not be read, so no
/// terminal is known to be without one. No document assigns no panes.
pub(super) fn assigned(doc: &Value) -> Option<BTreeSet<String>> {
    if doc.is_null() {
        return Some(BTreeSet::new());
    }
    match layout::placed(doc) {
        Layout::Placed(placed) => Some(placed),
        Layout::Unreadable(_) => None,
    }
}

/// A machine's desk reads by the order they were asked: a failed read newer
/// than the held index leaves child placement unknown (review 141), and an
/// answer older than that failure proves nothing about now.
#[derive(Default)]
pub(super) struct DeskReads {
    asked: u64,
    failed: u64,
    /// The machine's current link; each connection starts a new one.
    link: u64,
}
impl DeskReads {
    /// A connection starts, before its terminals are published: nothing read
    /// over an earlier link proves placement now (review 164: a suspend ends
    /// a link without the machine task's cleanup). The new link's id.
    pub fn begin_link(&mut self, held: Option<&mut HeldDesk>) -> u64 {
        self.link += 1;
        self.lost(held);
        self.link
    }
    /// The current link's id.
    #[cfg(test)]
    pub fn link(&self) -> u64 {
        self.link
    }
    /// A read asked on `link` was lost with it. Only the current link's end
    /// matters: a later link's reads stand (review 164).
    pub fn lost_on(&mut self, link: u64, held: Option<&mut HeldDesk>) {
        if link == self.link {
            self.lost(held);
        }
    }
    /// The next read's ticket.
    pub fn ask(&mut self) -> u64 {
        self.asked += 1;
        self.asked
    }
    /// A read failed: placement held from an older read is unknown now.
    pub fn failed(&mut self, ticket: u64, held: Option<&mut HeldDesk>) {
        self.failed = self.failed.max(ticket);
        if let Some(held) = held
            && held.proof < ticket
        {
            held.placement_known = false;
        }
    }
    /// The link ended: no read asked so far proves placement any more, also
    /// one whose answer is still being parsed after a reconnect (review 147:
    /// an automatic reconnect keeps the task epoch).
    pub fn lost(&mut self, held: Option<&mut HeldDesk>) {
        self.failed = self.asked;
        if let Some(held) = held {
            held.placement_known = false;
        }
    }
    /// Whether an answer to this read still proves placement.
    pub fn current(&self, ticket: u64) -> bool {
        ticket > self.failed
    }
}

/// Kept outside Live so a lost connection keeps the last seated view.
pub(super) struct HeldDesk {
    pub version: u64,
    /// The read it came from, which orders later answers.
    pub ticket: u64,
    /// Whether no read newer than `proof` failed since; `proof` is the
    /// newest read behind the placement, which an inherited proof keeps
    /// (review 200 R3).
    pub placement_known: bool,
    pub proof: u64,
    pub read: Result<Desk, DeskNote>,
    pub seated: DeskView,
    /// Read on the connection there is now, and no read failed since: only
    /// then is Rename offered (rename-from-phone D4).
    pub fresh: bool,
    /// Read once per document, so snapshots look children up instead of
    /// walking the desk for each.
    assigned: Option<BTreeSet<String>>,
}
impl HeldDesk {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        version: u64,
        read: Result<Desk, DeskNote>,
        assigned: Option<BTreeSet<String>>,
        terminals: &[Value],
        fresh: bool,
        ticket: u64,
        placement_known: bool,
        proof: u64,
    ) -> Self {
        let seated = seated(&read, terminals);
        Self {
            version,
            ticket,
            placement_known,
            proof,
            read,
            seated,
            fresh,
            assigned,
        }
    }
    pub fn reseat(&mut self, terminals: &[Value]) {
        self.seated = seated(&self.read, terminals);
    }
    /// The seated layout as the phone shows it: offering Rename only while
    /// it is fresh.
    pub fn view(&self) -> DeskView {
        let mut view = self.seated.clone();
        if !self.fresh {
            for space in &mut view.spaces {
                space.renamable = false;
                for tab in &mut space.tabs {
                    tab.renamable = false;
                    for cell in &mut tab.cells {
                        cell.pane_id = None;
                    }
                }
            }
        }
        view
    }

    /// Whether the document assigns this terminal a pane, before seating
    /// (which empties child panes for Spaces); None when that is unknown.
    pub fn has_pane(&self, address: &str) -> Option<bool> {
        #[cfg(test)]
        PLACEMENT_WORK.with(|w| w.set(w.get() + 1));
        self.assigned
            .as_ref()
            .filter(|_| self.placement_known)
            .map(|set| set.contains(address))
    }
}
fn seated(read: &Result<Desk, DeskNote>, terminals: &[Value]) -> DeskView {
    let empty = Desk { spaces: vec![] };
    let (desk, loose) = layout::seat(read.as_ref().unwrap_or(&empty), terminals);
    let note = read.as_ref().err().map(|n| match n {
        DeskNote::NoDocument => DeskNoteView::NoDocument,
        DeskNote::Unreadable => DeskNoteView::Unreadable,
    });
    DeskView {
        spaces: desk
            .spaces
            .into_iter()
            .map(|s| DeskSpaceView {
                id: s.id,
                name: s.name,
                own_name: s.own_name,
                renamable: s.renamable,
                unreadable_tabs: s.unreadable_tabs,
                tabs: s
                    .tabs
                    .into_iter()
                    .map(|t| DeskTabView {
                        id: t.id,
                        name: t.name,
                        own_name: t.own_name,
                        renamable: t.renamable,
                        cells: t
                            .cells
                            .into_iter()
                            .map(|c| DeskCellView {
                                pane: match c.pane {
                                    DeskPane::Terminal { address } => {
                                        DeskPaneView::Terminal { address }
                                    }
                                    DeskPane::Placeholder { label } => {
                                        DeskPaneView::Placeholder { label }
                                    }
                                    DeskPane::Vacant => DeskPaneView::Vacant,
                                },
                                x: c.x,
                                y: c.y,
                                w: c.w,
                                h: c.h,
                                pane_id: c.id,
                                title: c.title,
                            })
                            .collect(),
                    })
                    .collect(),
            })
            .collect(),
        loose,
        note,
    }
}
