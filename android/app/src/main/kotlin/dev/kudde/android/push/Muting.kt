package dev.kudde.android.push

import dev.kudde.android.ui.agents.AgentKey

/**
 * "Mute alerts" and "Unmute alerts" (mute-session spec, "One agent can be
 * muted"): [setMuted] sets or removes the terminal's label on the desk; a mute
 * that took removes the agent's shown alert through [removeShown]. Blocks:
 * call [set] off the main thread.
 */
class Muting(
    private val setMuted: (AgentKey, Boolean) -> Boolean,
    private val removeShown: (AgentKey) -> Unit,
) {
    /** True when the desk took it. */
    fun set(key: AgentKey, mute: Boolean): Boolean {
        val took = setMuted(key, mute)
        if (took && mute) removeShown(key)
        return took
    }
}
