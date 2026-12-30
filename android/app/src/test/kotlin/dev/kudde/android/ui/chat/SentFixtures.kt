package dev.kudde.android.ui.chat

import uniffi.kudde_mobile.ChatRow
import uniffi.kudde_mobile.ChatSentFile

// Invented files an agent sends (sent-files, #45): a screenshot, a clip, notes,
// a report and an archive, as the bridge hands them to the app.
object SentFixtures {
    fun file(
        name: String,
        kind: String,
        size: Long? = 1_000L,
        mediaType: String? = null,
        delivered: Boolean = true,
        id: String = "id-$name",
    ) = ChatSentFile(
        path = "/tmp/website/$name",
        name = name,
        size = size?.toULong(),
        mediaType = mediaType,
        kind = kind,
        delivered = delivered,
        fileId = id,
        cacheKey = "s-website/$id",
    )

    val shot = file("shot.png", "image", 312_000, "image/png")
    val second = file("after.png", "image", 280_000, "image/png")
    val clip = file("clip.mp4", "video", 4_800_000, "video/mp4")
    val notes = file("notes.md", "markdown", 2_400, "text/markdown")
    val report = file("report.pdf", "other", 1_200_000, "application/pdf")
    val page = file("report.html", "other", 18_000, "text/html")
    val archive = file("build.zip", "other", 3_100_000, "application/zip")
    val refused = file("dump.zip", "other", 58_000_000, "application/zip", delivered = false)

    fun files(key: String, caption: String, vararg files: ChatSentFile, display: String = "render") =
        ChatRow(key, "files", caption, "", emptyList(), emptyList(), display, files.toList())
}
