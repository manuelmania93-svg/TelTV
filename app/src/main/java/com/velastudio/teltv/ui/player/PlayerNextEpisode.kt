package com.velastudio.teltv.ui.player

import com.velastudio.teltv.data.local.PlaylistDao
import com.velastudio.teltv.data.local.VideoIndexDao
import com.velastudio.teltv.data.local.VideoIndexEntity
import com.velastudio.teltv.data.repository.TelegramEpisodeKey
import com.velastudio.teltv.util.findNextFolderEpisode

internal data class PlayerNextEpisode(val video: VideoIndexEntity, val leavesPlaylist: Boolean = false)

/** Resolve one target per video/mode so the countdown and both ways of advancing agree. */
internal suspend fun resolvePlayerNextEpisode(
    mediaId: String,
    playlistId: Long?,
    shuffleSource: TelegramEpisodeKey?,
    videos: VideoIndexDao,
    playlists: PlaylistDao,
    findRandom: suspend (TelegramEpisodeKey) -> VideoIndexEntity?,
    refreshNewest: suspend (Long) -> Unit,
): PlayerNextEpisode? {
    if (shuffleSource != null) {
        val picked = findRandom(shuffleSource) ?: return null
        val leavesPlaylist = playlistId != null && playlists.getItemPosition(playlistId, picked.mediaId) == null
        return PlayerNextEpisode(picked, leavesPlaylist)
    }
    val next = if (playlistId != null) {
        val position = playlists.getItemPosition(playlistId, mediaId) ?: -1
        playlists.nextItem(playlistId, position)?.let { videos.getByMediaId(it.mediaId) }
    } else {
        val current = videos.getByMediaId(mediaId) ?: return null
        findNextFolderEpisode(current, videos, refreshNewest)
    }
    return next?.let { PlayerNextEpisode(it) }
}
