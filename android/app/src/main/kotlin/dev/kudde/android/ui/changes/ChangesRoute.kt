package dev.kudde.android.ui.changes

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.kudde.android.ui.terminal.LineIcon
import dev.kudde.android.ui.terminal.TitleBarMenuItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uniffi.kudde_mobile.ChangesCommitFiles
import uniffi.kudde_mobile.ChangesDiff
import uniffi.kudde_mobile.ChangesInterface
import uniffi.kudde_mobile.ChangesList
import uniffi.kudde_mobile.ChangesView

// The Changes screen over the terminal route (design D5, D6): it reads while
// it shows and the phone's screen is on, and sends nothing to the terminal,
// which stays as it was under it.

/** How long one wait for a reason to read lasts; leaving waits at most this long for the hub. */
private const val WAIT_MS = 5_000u

/**
 * Reads, shows, then waits for the hub to ask for the next read (a status or
 * turn event, the connection back). On cancellation (leaving, the screen
 * off) the hub hears at once, without waiting for a read in progress, and
 * runs no further git call for it; then it holds no events.
 */
suspend fun followChanges(changes: ChangesInterface, waitMs: UInt = WAIT_MS, show: (ChangesView) -> Unit): Unit = coroutineScope {
    changes.resume()
    // The blocking calls cannot be interrupted, so the loop runs beside the wait for cancellation.
    launch {
        while (true) {
            val view = withContext(Dispatchers.IO) { changes.read() }
            show(view)
            while (!withContext(Dispatchers.IO) { changes.waitChange(waitMs) }) Unit
        }
    }
    try {
        awaitCancellation()
    } finally {
        withContext(NonCancellable + Dispatchers.IO) { changes.leave() }
    }
}

enum class ChangesBack { ToList, ToCommit, Close }

/** Back from a diff shows the list (a commit's diff: that commit's files); from a commit's files the list; from the list it closes the screen. */
fun backFrom(view: ChangesView): ChangesBack = when {
    view.open != null && view.commit != null -> ChangesBack.ToCommit
    view.open != null || view.commit != null -> ChangesBack.ToList
    else -> ChangesBack.Close
}

/** A tapped commit, drawn reading before the hub has read its files. */
fun openingCommit(view: ChangesView, id: String): ChangesView =
    view.copy(commit = id, commitMetadata = listedCommit(view, id), files = ChangesCommitFiles.Reading, open = null, diff = null)

/** A commit's files again, without waiting for the hub. */
fun toFiles(view: ChangesView): ChangesView = view.copy(open = null, diff = null)

/** A tapped file, drawn reading before the hub has fetched it. */
fun opening(view: ChangesView, path: String): ChangesView = view.copy(open = path, diff = ChangesDiff.Reading)

/** The list again, without waiting for the hub. */
fun toList(view: ChangesView): ChangesView = view.copy(open = null, diff = null, commit = null, files = null, commitMetadata = null)

/**
 * The Changes screen for one terminal: [changes] is the hub's object (null
 * without a hub), [agent] and [space] name it in the title bar.
 */
@Composable
fun ChangesRoute(changes: ChangesInterface?, agent: String, space: String, onClose: () -> Unit) {
    var view by remember(changes) {
        mutableStateOf(ChangesView(if (changes == null) ChangesList.Failed(null) else ChangesList.Reading, null, null))
    }
    var whole by remember(changes) { mutableStateOf(false) }
    var actions by remember(changes) { mutableStateOf<CoroutineScope?>(null) }
    val listScroll = rememberLazyListState()
    // A diff keeps its place when it is read again; another file starts at its top.
    val diffScroll = remember(view.commit, view.open) { LazyListState() }
    val filesScroll = remember(view.commit) { LazyListState() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(changes) {
        if (changes == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            actions = this
            try {
                followChanges(changes) { view = it }
            } finally {
                actions = null
            }
        }
    }
    fun open(path: String?) {
        val c = changes ?: return
        val scope = actions ?: return
        whole = false
        view = if (path == null) toFiles(view) else opening(view, path)
        scope.launch { view = withContext(Dispatchers.IO) { c.open(path) } }
    }
    fun openCommit(id: String?) {
        val c = changes ?: return
        val scope = actions ?: return
        whole = false
        view = if (id == null) toList(view) else openingCommit(view, id)
        scope.launch { view = withContext(Dispatchers.IO) { c.openCommit(id) } }
    }
    val back = {
        when (backFrom(view)) {
            ChangesBack.ToCommit -> open(null)
            ChangesBack.ToList -> if (view.open != null) open(null) else openCommit(null)
            ChangesBack.Close -> onClose()
        }
    }
    // A file or a commit owns the ordinary step back. On the list, the host
    // owns Back so its predictive pop can seek, cancel and commit the cover.
    BackHandler(enabled = backFrom(view) != ChangesBack.Close, onBack = back)
    ChangesScreen(
        agent = agent,
        space = space,
        view = view,
        whole = whole,
        onBack = back,
        onOpen = { open(it) },
        onRetry = {
            val c = changes
            if (c != null) actions?.launch { view = withContext(Dispatchers.IO) { c.read() } }
        },
        onWhole = { whole = true },
        listScroll = listScroll,
        diffScroll = diffScroll,
        onOpenCommit = { openCommit(it) },
        filesScroll = filesScroll,
    )
}

/** Changes as the title bar menu's item (changes-view; spaces spec, decision 11): shown and spoken as its word. */
fun changesMenuItem(onClick: () -> Unit) = TitleBarMenuItem(CHANGES, LineIcon.Changes, onClick = onClick)
