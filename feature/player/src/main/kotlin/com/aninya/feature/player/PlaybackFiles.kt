package com.aninya.feature.player

import com.aninya.core.model.VideoStream
import kotlinx.coroutines.Deferred

internal data class PlaybackFile(val animeId: String, val episode: Int, val stream: VideoStream)

/** Main-thread handoff between the selected stream, libmpv and the final Room write. */
internal class PlaybackFiles(private val release: (PlaybackFile, Deferred<Boolean>) -> Unit) {
    private var playing: PlaybackFile? = null
    private var pending: Pair<PlaybackFile, Deferred<Boolean>>? = null
    private var attached = false
    private var cleared = false

    fun attach() {
        attached = true
    }

    fun ready(file: PlaybackFile) {
        if (!attached || cleared) return
        playing = file
        if (pending?.first?.stream?.url != file.stream.url) releasePending()
    }

    fun isPlaying(file: PlaybackFile): Boolean = file == playing

    fun saving(file: PlaybackFile, watched: Boolean, saved: Deferred<Boolean>) {
        if (file != playing) return
        pending = if (watched && file.stream.offlineQuality != null) file to saved else null
    }

    fun detach() {
        attached = false
        playing = null
        if (cleared) releasePending()
    }

    fun clear() {
        cleared = true
        // A configuration change detaches the engine but keeps its ViewModel.
        // On navigation away the two callbacks may run in either order.
        if (!attached) releasePending()
    }

    private fun releasePending() {
        val (file, saved) = pending ?: return
        pending = null
        release(file, saved)
    }
}
