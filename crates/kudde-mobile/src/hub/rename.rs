//! Renaming a space, tab or pane in a machine's `herdr-app` document
//! (rename-from-phone D1-D2): read, change the one field, write with the
//! version read; on `conflict` read again and apply the same change, at most
//! three tries. The outcomes carry no text: the app maps them to its own.

use std::sync::Arc;

use herdr_proto::rpc::CallError;
use herdr_proto::{json_text, layout};
use serde_json::{Value, json};

use super::HubCore;
use super::start::LAYOUT_DOC;

/// What to rename, by the id the desk view gives it: `DeskSpaceView.id`,
/// `DeskTabView.id`, or a pane's `DeskCellView.pane_id`.
#[derive(Clone, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RenameTarget {
    Space { id: String },
    Tab { id: String },
    Pane { id: String },
}

/// How a rename ended.
#[derive(Clone, Copy, Debug, PartialEq, Eq, uniffi::Enum)]
pub enum RenameOutcome {
    /// Written; the desk and the phone follow the document's change.
    Renamed,
    /// The space, tab or pane is not in the document (any more): nothing was
    /// written.
    Gone,
    /// Three writes in a row were refused with `conflict`.
    DeskKeptChanging,
    /// The machine is not connected, or the connection went during the rename.
    NotConnected,
    /// The machine refused the read or the write otherwise (noted in the log),
    /// or did not answer.
    Failed,
}

impl From<&RenameTarget> for layout::RenameTarget {
    fn from(t: &RenameTarget) -> Self {
        match t {
            RenameTarget::Space { id } => layout::RenameTarget::Space(id.clone()),
            RenameTarget::Tab { id } => layout::RenameTarget::Tab(id.clone()),
            RenameTarget::Pane { id } => layout::RenameTarget::Pane(id.clone()),
        }
    }
}

impl HubCore {
    /// Renames `target` on `machine` to `name` ("" removes a pane's name and
    /// gives a tab its number, a space its folder).
    pub(crate) async fn rename(
        self: &Arc<Self>,
        machine: &str,
        target: RenameTarget,
        name: String,
    ) -> RenameOutcome {
        let Some(conn) = self.live_conn(machine) else {
            return RenameOutcome::NotConnected;
        };
        let target = layout::RenameTarget::from(&target);
        let failed = |what: &str, e: &CallError| {
            if matches!(e, CallError::Lost) {
                return RenameOutcome::NotConnected;
            }
            self.note(&format!("{machine}: {what} {LAYOUT_DOC} to rename: {e}"));
            RenameOutcome::Failed
        };
        // A read that failed withdraws the offer, as a background one does
        // (D4).
        let stale = || {
            self.with(|_, st| {
                let current = st.live.get(machine).is_some_and(|l| l.epoch == conn.epoch);
                if let Some(held) = st.desks.get_mut(machine).filter(|_| current) {
                    held.fresh = false;
                }
            });
        };
        // The document travels as the core's text, so nothing in it is
        // rounded on its way back (D1).
        let get = json!({"name": LAYOUT_DOC}).to_string();
        for _ in 0..TRIES {
            let got = match conn.client.call_text("doc.get", &get).await {
                Ok(got) => got,
                Err(e) => {
                    if !matches!(e, CallError::Lost) {
                        stale();
                    }
                    return failed("reading", &e);
                }
            };
            // A write carries the version this read gave, or is not sent (D2).
            let Some(version) = json_text::at(&got, "/version")
                .filter(|v| v.starts_with(|c: char| c == '-' || c.is_ascii_digit()))
            else {
                self.note(&format!(
                    "{machine}: reading {LAYOUT_DOC} to rename: no version"
                ));
                stale();
                return RenameOutcome::Failed;
            };
            let value = json_text::at(&got, "/value").unwrap_or("null");
            let Some(value) = layout::set_name_text(value, &target, &name) else {
                return RenameOutcome::Gone;
            };
            let name_text = Value::from(LAYOUT_DOC);
            let set = format!(r#"{{"name":{name_text},"value":{value},"version":{version}}}"#);
            match conn.client.call_text("doc.set", &set).await {
                Ok(_) => return RenameOutcome::Renamed,
                Err(e) if e.kind() == Some("conflict") => {}
                Err(e) => return failed("writing", &e),
            }
        }
        self.note(&format!(
            "{machine}: {LAYOUT_DOC} kept changing; rename tried {TRIES} times"
        ));
        RenameOutcome::DeskKeptChanging
    }
}

/// Writes tried before giving up on a desk that keeps changing (D2).
const TRIES: usize = 3;
