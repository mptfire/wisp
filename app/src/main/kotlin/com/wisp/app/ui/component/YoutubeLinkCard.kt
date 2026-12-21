package com.wisp.app.ui.component

// YouTube links open externally via LinkPreview (no in-app WebView modal).
// Helper retained solely for URL recognition / unit tests.
private val youtubeIdExtractRegex = Regex(
    """(?:https?://)?(?:www\.|m\.)?(?:youtube\.com/(?:watch\?.*v=|shorts/|embed/|live/)|youtu\.be/)([a-zA-Z0-9_-]{11})""",
    RegexOption.IGNORE_CASE
)

internal fun extractYoutubeVideoId(url: String): String? =
    youtubeIdExtractRegex.find(url)?.groupValues?.getOrNull(1)
