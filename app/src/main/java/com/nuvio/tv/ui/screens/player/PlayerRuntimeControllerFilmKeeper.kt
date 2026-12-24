package com.nuvio.tv.ui.screens.player

import androidx.annotation.StringRes
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Stream
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import stream.streammux.tv.PlayerPresence

/** What stream.streammux.tv.FilmKeeper does with the player. */

/** An error is being dealt with: the last picture stays, and a start keeps its loading screen. */
internal fun PlayerRuntimeController.showTrying() {
    _uiState.update {
        it.copy(
            error = null,
            isBuffering = true,
            showLoadingOverlay = !hasRenderedFirstFrame && it.loadingOverlayEnabled,
            showPauseOverlay = false
        )
    }
}

internal fun PlayerRuntimeController.showCannotPlay(@StringRes text: Int) {
    cancelNextEpisodeAutoPlayOnFatalError()
    _uiState.update {
        it.copy(
            error = context.getString(text),
            canPlayWithoutAudio = false,
            showSwitchToMpvErrorAction = false,
            isBuffering = false,
            showLoadingOverlay = false,
            showPauseOverlay = false,
            loadingIssueReportVisible = false,
            loadingIssueElapsedMs = 0L,
            playbackEnded = false,
            postPlayMode = null
        )
    }
}

/** The same link again, from the same second. */
internal fun PlayerRuntimeController.openAgain() {
    val player = _exoPlayer
    if (player == null) return rebuildAt(currentPlaybackPositionMs() ?: 0L)
    player.currentPosition.takeIf { it > 0L }?.let { player.seekTo((it - 1).coerceAtLeast(0L)) }
    player.prepare()
    player.playWhenReady = !userPausedManually
}

private fun PlayerRuntimeController.rebuildAt(positionMs: Long) {
    showRecoveryOverlay()
    releasePlayer(flushPlaybackState = false)
    if (positionMs > 0L) _uiState.update { it.copy(pendingSeekPosition = positionMs) }
    reinitializeCurrentStream(startPaused = userPausedManually)
}

/** The film goes on in [link] from the second it is at, with the sound and the subtitles it has. */
internal fun PlayerRuntimeController.passTo(link: String, rebuild: Boolean) {
    val positionMs = (currentPlaybackPositionMs() ?: 0L).coerceAtLeast(0L)
    currentStreamUrl = link
    currentStreamCacheKey = null
    streamCacheKey?.let { key -> scope.launch { streamLinkCacheDataStore.remove(key) } }
    resetErrorRetryState()
    val before = _uiState.value
    _uiState.update { it.copy(currentStreamUrl = link, error = null) }
    val player = _exoPlayer
    if (player == null || rebuild || isUsingMpvEngine()) return rebuildAt(positionMs)

    pendingAudioSelectionAfterSubtitleRefresh = captureCurrentAudioSelectionForSubtitleRefresh(player)
    val attached = before.addonSubtitles.filter { addonSubtitleKey(it) in attachedAddonSubtitleKeys }
    before.selectedAddonSubtitle?.takeIf { it in attached && !isSidecarAddonSubtitleActive() }?.let {
        pendingAddonSubtitleLanguage = PlayerSubtitleUtils.normalizeLanguageCode(it.lang)
        pendingAddonSubtitleTrackId = buildAddonSubtitleTrackId(it)
    }
    before.subtitleTracks.getOrNull(before.selectedSubtitleTrackIndex)?.let { keepSubtitle(player, it) }
    player.setMediaSource(
        mediaSourceFactory.createMediaSource(
            context = context,
            url = link,
            headers = currentHeaders,
            subtitleConfigurations = attached.map(::toSubtitleConfiguration),
            subtitleRoutes = subtitleRoutes(attached),
            filename = currentFilename,
            responseHeaders = currentStreamResponseHeaders,
            mimeTypeOverride = currentStreamMimeType,
            audioDelayUsProvider = audioDelayUs::get
        ),
        positionMs
    )
    player.prepare()
    player.playWhenReady = !userPausedManually
}

/** The new link brings its own subtitles: the chosen one is chosen again. */
private fun PlayerRuntimeController.keepSubtitle(player: Player, chosen: TrackInfo) {
    val link = currentStreamUrl
    player.addListener(object : Player.Listener {
        override fun onTracksChanged(tracks: Tracks) {
            if (tracks.isEmpty) return
            player.removeListener(this)
            scope.launch {
                delay(300L) // after the player's own look at the tracks
                if (currentStreamUrl != link) return@launch
                val state = _uiState.value
                val same = state.subtitleTracks.filter { it.language == chosen.language && it.isForced == chosen.isForced }
                val index = state.subtitleTracks.indexOf(same.firstOrNull { it.name == chosen.name } ?: same.firstOrNull())
                if (index >= 0 && index != state.selectedSubtitleTrackIndex) selectSubtitleTrack(index)
            }
        }
    })
}

/** What StreamMux answers for the title now, leaving the saved answer aside. */
internal suspend fun PlayerRuntimeController.searchLink(): Stream? {
    val request = currentSourceStreamsRequest() ?: return null
    var found: Stream? = null
    streamRepository.getStreamsFromAllAddons(
        type = request.type,
        videoId = request.videoId,
        season = request.season,
        episode = request.episode,
        forceRefresh = true,
        contentId = contentId
    ).collect { result ->
        if (result is NetworkResult.Success) found = result.data.flatMap { it.streams }
            .firstOrNull { stream -> stream.getStreamUrl()?.let { PlayerPresence.addressOf(it, "ping") } != null } ?: found
    }
    return found
}
