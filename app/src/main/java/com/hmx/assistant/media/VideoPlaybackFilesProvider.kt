package com.hmx.assistant.media

import androidx.core.content.FileProvider

/** Give the video copied from the cache for playback to the system player at the read-only content:// address; the workspace itself is not open. */
class VideoPlaybackFilesProvider : FileProvider()