package dev.kudde.android.ui.terminal

import dev.kudde.android.ui.agents.AgentKey

/** Full frame snapshots owned by this app process. Main thread only. */
class LastScreens(private val maxBytes: Int = 4 * 1024 * 1024) {
    private val frames = linkedMapOf<AgentKey, ByteArray>()
    private var bytes = 0

    operator fun get(key: AgentKey): ByteArray? = frames[key]

    fun save(key: AgentKey, frame: ByteArray) {
        if (frame.size > maxBytes) return
        frames.remove(key)?.let { bytes -= it.size }
        val oldest = frames.values.iterator()
        while (frame.size > maxBytes - bytes) {
            bytes -= oldest.next().size
            oldest.remove()
        }
        frames[key] = frame
        bytes += frame.size
    }
}
