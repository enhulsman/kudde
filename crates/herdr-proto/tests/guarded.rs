//! A guarded terminal write against a transport that behaves like the pinned
//! russh `ChannelTx` (review 139, high): once it has send window, `poll_write`
//! copies the frame and parks it; with the session queue full it answers
//! Pending, and its next `poll_write` sends the parked frame whatever buffer
//! it is given. A write cancelled after that point must never reach the core,
//! inside the next frame or on its own: the connection ends instead.

use herdr_proto::rpc::Client;
use herdr_proto::viewer::{Mode, Viewer};
use herdr_proto::wire::{self, Frame};
use serde_json::{Value, json};
use std::pin::Pin;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::task::{Context, Poll, Waker};
use std::time::Duration;
use tokio::io::{AsyncWrite, AsyncWriteExt, DuplexStream, ReadHalf, WriteHalf};

const PHONE: (u16, u16) = (60, 30);
const DESK: (u16, u16) = (180, 50);

/// The send queue: closed holds every write, opening wakes the writer.
#[derive(Clone, Default)]
struct Queue(Arc<Mutex<(bool, Option<Waker>)>>);

impl Queue {
    fn full(&self) {
        self.0.lock().unwrap().0 = true;
    }
    fn room(&self) {
        let w = {
            let mut q = self.0.lock().unwrap();
            q.0 = false;
            q.1.take()
        };
        if let Some(w) = w {
            w.wake();
        }
    }
}

/// russh's `ChannelTx` in miniature: the frame is parked before the queue has
/// room and the parked bytes go out on the next poll, whatever it is given.
struct Parking {
    inner: WriteHalf<DuplexStream>,
    queue: Queue,
    parked: Option<Vec<u8>>,
}

impl AsyncWrite for Parking {
    fn poll_write(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        buf: &[u8],
    ) -> Poll<std::io::Result<usize>> {
        let this = &mut *self;
        let parked = this.parked.get_or_insert_with(|| buf.to_vec()).clone();
        {
            let mut q = this.queue.0.lock().unwrap();
            if q.0 {
                q.1 = Some(cx.waker().clone());
                return Poll::Pending;
            }
        }
        match Pin::new(&mut this.inner).poll_write(cx, &parked) {
            Poll::Ready(Ok(n)) => {
                assert_eq!(n, parked.len(), "the test pipe takes whole frames");
                this.parked = None;
                Poll::Ready(Ok(n))
            }
            other => other,
        }
    }
    fn poll_flush(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<std::io::Result<()>> {
        Pin::new(&mut self.inner).poll_flush(cx)
    }
    fn poll_shutdown(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<std::io::Result<()>> {
        Pin::new(&mut self.inner).poll_shutdown(cx)
    }
}

struct FakeCore {
    r: ReadHalf<DuplexStream>,
    w: WriteHalf<DuplexStream>,
}

impl FakeCore {
    /// The next frame, or None once the phone closed the connection.
    async fn frame(&mut self) -> Option<Frame> {
        wire::read_frame(&mut self.r).await.ok().flatten()
    }
    async fn next(&mut self) -> Frame {
        loop {
            let f = self.frame().await.expect("the phone closed the connection");
            if f.kind != wire::CREDIT {
                return f;
            }
        }
    }
    async fn send(&mut self, channel: u32, kind: u8, payload: &[u8]) {
        let _ = self
            .w
            .write_all(&wire::encode(channel, kind, payload))
            .await;
    }
    async fn reply(&mut self, id: &Value, result: Value) {
        let msg = json!({"jsonrpc": "2.0", "id": id, "result": result});
        self.send(0, wire::DATA, msg.to_string().as_bytes()).await;
    }
    async fn attach(&mut self, channel: u32, (cols, rows): (u16, u16)) {
        let f = self.next().await;
        let req: Value = serde_json::from_slice(&f.payload).unwrap();
        assert_eq!(req["method"], "terminal.attach");
        let terminal = json!({"address": "t3", "cols": cols, "rows": rows});
        self.reply(
            &req["id"],
            json!({"channel": channel, "terminal": terminal}),
        )
        .await;
    }
    /// Every frame until the phone closes the connection or `quiet` passes
    /// without one.
    async fn drain(&mut self, quiet: Duration) -> (Vec<Frame>, bool) {
        let mut seen = vec![];
        loop {
            match tokio::time::timeout(quiet, self.frame()).await {
                Ok(Some(f)) => seen.push(f),
                Ok(None) => return (seen, true),
                Err(_) => return (seen, false),
            }
        }
    }
}

fn connect() -> (Client, FakeCore, Queue) {
    let (app, core) = tokio::io::duplex(1 << 20);
    let (app_r, app_w) = tokio::io::split(app);
    let (r, w) = tokio::io::split(core);
    let queue = Queue::default();
    let writer = Parking {
        inner: app_w,
        queue: queue.clone(),
        parked: None,
    };
    (Client::start(app_r, writer), FakeCore { r, w }, queue)
}

/// A viewer typing on channel 9 (the core asked twice: watch, then lead).
async fn typing(client: &Client, core: &mut FakeCore) -> Viewer {
    let c = client.clone();
    let open = tokio::spawn(async move { Viewer::watch(&c, "t3", PHONE).await });
    core.attach(7, DESK).await;
    let (mut viewer, _) = open.await.unwrap().unwrap();
    let typed = tokio::spawn(async move {
        let r = viewer.input(b"y").await;
        (viewer, r)
    });
    let close = core.next().await;
    assert_eq!((close.channel, close.kind), (7, wire::CLOSE));
    core.attach(9, PHONE).await;
    let input = core.next().await;
    assert_eq!(
        (input.channel, input.payload.as_slice()),
        (9, b"y".as_slice())
    );
    let (viewer, r) = typed.await.unwrap();
    assert_eq!(r.unwrap().unwrap().mode, Mode::Typing);
    viewer
}

/// Starts a guarded write of `bytes` while the queue is full, lets the
/// transport park it, then cancels it.
async fn park_then_cancel(
    viewer: Arc<Viewer>,
    queue: &Queue,
    bytes: &'static [u8],
) -> tokio::task::JoinHandle<bool> {
    queue.full();
    let current = Arc::new(AtomicBool::new(true));
    let flag = current.clone();
    let write = tokio::spawn(async move {
        viewer
            .write_current(bytes, move || flag.load(Ordering::SeqCst))
            .await
    });
    tokio::time::sleep(Duration::from_millis(50)).await;
    assert!(!write.is_finished(), "the transport holds the write");
    current.store(false, Ordering::SeqCst);
    write
}

fn sent_on(frames: &[Frame], channel: u32, bytes: &[u8]) -> bool {
    frames
        .iter()
        .any(|f| f.channel == channel && f.kind == wire::DATA && f.payload == bytes)
}

#[tokio::test]
async fn a_cancelled_enter_parked_by_the_transport_never_reaches_the_core() {
    for bytes in [b"\r".as_slice(), b"\x1b[A".as_slice()] {
        {
            let (client, mut core, queue) = connect();
            let viewer = Arc::new(typing(&client, &mut core).await);
            let write = park_then_cancel(viewer.clone(), &queue, bytes).await;
            // The queue gets room only after the cancel; then an ordinary frame.
            queue.room();
            let c = client.clone();
            let call = tokio::spawn(async move { c.call("test.marker", json!({})).await });
            let (frames, closed) = core.drain(Duration::from_millis(500)).await;
            assert!(
                !sent_on(&frames, 9, bytes),
                "{bytes:?}: the cancelled key reached the core: {frames:?}"
            );
            // Either the ordinary frame arrived whole, or the connection closed cleanly.
            let marker = frames.iter().any(|f| {
                f.channel == 0
                    && f.kind == wire::DATA
                    && serde_json::from_slice::<Value>(&f.payload)
                        .is_ok_and(|v| v["method"] == "test.marker")
            });
            assert!(
                marker || closed,
                "{bytes:?}: neither the next frame nor a close: {frames:?}"
            );
            assert!(
                !write.await.unwrap(),
                "{bytes:?}: a cancelled write reports not sent"
            );
            drop(call);
        }
    }
}

#[tokio::test]
async fn a_write_the_transport_holds_still_goes_out_whole_when_not_cancelled() {
    let (client, mut core, queue) = connect();
    let viewer = Arc::new(typing(&client, &mut core).await);
    queue.full();
    let v = viewer.clone();
    let write = tokio::spawn(async move { v.write_current(b"\r", || true).await });
    tokio::time::sleep(Duration::from_millis(250)).await;
    assert!(!write.is_finished());
    queue.room();
    assert!(write.await.unwrap(), "delivered once the queue had room");
    let c = client.clone();
    let call = tokio::spawn(async move { c.call("test.marker", json!({})).await });
    let (frames, closed) = core.drain(Duration::from_millis(300)).await;
    assert!(!closed, "{frames:?}");
    // The Enter went out on its own before; the marker follows whole.
    assert!(
        frames
            .iter()
            .any(|f| f.channel == 0 && f.kind == wire::DATA),
        "{frames:?}"
    );
    drop(call);
}

#[tokio::test]
async fn a_cancelled_write_is_released_while_the_transport_stays_blocked() {
    // Review 139 (medium): cancellation only changed a predicate nobody
    // rechecked, so a stalled transport kept the write (and the terminal
    // task awaiting it) forever, also with the core still sending.
    let (client, mut core, queue) = connect();
    let viewer = Arc::new(typing(&client, &mut core).await);
    let write = park_then_cancel(viewer.clone(), &queue, b"\r").await;
    core.send(9, wire::DATA, b"output keeps coming").await;
    let done = tokio::time::timeout(Duration::from_secs(1), write).await;
    assert_eq!(
        done.ok().map(Result::unwrap),
        Some(false),
        "released, not sent"
    );
    // The parked bytes are never sent: the connection ended instead.
    queue.room();
    let (frames, _) = core.drain(Duration::from_millis(300)).await;
    assert!(!sent_on(&frames, 9, b"\r"), "{frames:?}");
}
