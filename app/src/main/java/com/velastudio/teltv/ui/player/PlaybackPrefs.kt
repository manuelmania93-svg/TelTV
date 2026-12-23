package com.velastudio.teltv.ui.player

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.velastudio.teltv.player.SubtitleSync
import com.velastudio.teltv.player.SubtitleTiming

private val Context.playbackDataStore by preferencesDataStore(name = "playback_prefs")

/** Lets Settings offer shared short and minute skip choices, used by the player controls. */
class PlaybackPrefs(private val context: Context) {
    companion object {
        val KEY_SKIP_MS = longPreferencesKey("skip_increment_ms")
        val KEY_ASPECT_RATIO_4X3 = intPreferencesKey("aspect_ratio_4x3")
        val KEY_AUTOPLAY = booleanPreferencesKey("autoplay_enabled")
        private val KEY_SHUFFLE = booleanPreferencesKey("shuffle_enabled")
        val KEY_DIALOGUE_BOOST = booleanPreferencesKey("dialogue_boost")
        val KEY_FAST_MODE = booleanPreferencesKey("fast_mode_enabled")
        val KEY_SHOW_PINNED = booleanPreferencesKey("show_pinned_videos")
        val KEY_SUBTITLE_SIZE = stringPreferencesKey("subtitle_size")
        val KEY_SUBTITLE_COLOR = stringPreferencesKey("subtitle_color")
        val KEY_SUBTITLE_LANGUAGE = stringPreferencesKey("subtitle_language")
        const val DEFAULT_SKIP_MS = com.velastudio.teltv.player.SeekSteps.DEFAULT_MS
        const val DEFAULT_AUTOPLAY = true
    }

    val dialogueBoostEnabled: Flow<Boolean> = context.playbackDataStore.data.map {
        it[KEY_DIALOGUE_BOOST] ?: false
    }

    suspend fun setDialogueBoostEnabled(enabled: Boolean) {
        context.playbackDataStore.edit { it[KEY_DIALOGUE_BOOST] = enabled }
    }

    /** Language chosen in the online-subtitle picker (ISO 639-1). German until the user picks another. */
    val subtitleLanguage: Flow<String> = context.playbackDataStore.data.map {
        it[KEY_SUBTITLE_LANGUAGE] ?: com.velastudio.teltv.util.SubtitleLanguages.DEFAULT_CODE
    }

    suspend fun setSubtitleLanguage(code: String) {
        context.playbackDataStore.edit { it[KEY_SUBTITLE_LANGUAGE] = code }
    }

    val subtitleSize: Flow<String> = context.playbackDataStore.data.map {
        it[KEY_SUBTITLE_SIZE] ?: "LARGE"
    }

    suspend fun setSubtitleSize(size: String) {
        context.playbackDataStore.edit { it[KEY_SUBTITLE_SIZE] = size }
    }

    val subtitleColor: Flow<String> = context.playbackDataStore.data.map {
        it[KEY_SUBTITLE_COLOR] ?: "WHITE"
    }

    suspend fun setSubtitleColor(color: String) {
        context.playbackDataStore.edit { it[KEY_SUBTITLE_COLOR] = color }
    }

    val autoPlayEnabled: Flow<Boolean> = context.playbackDataStore.data.map {
        it[KEY_AUTOPLAY] ?: DEFAULT_AUTOPLAY
    }

    suspend fun setAutoPlayEnabled(enabled: Boolean) {
        context.playbackDataStore.edit { it[KEY_AUTOPLAY] = enabled }
    }

    val shuffleEnabled: Flow<Boolean> = context.playbackDataStore.data.map {
        it[KEY_SHUFFLE] ?: false
    }

    suspend fun setShuffleEnabled(enabled: Boolean) {
        context.playbackDataStore.edit { it[KEY_SHUFFLE] = enabled }
    }

    val skipIncrementMs: Flow<Long> = context.playbackDataStore.data.map {
        com.velastudio.teltv.player.SeekSteps.normalize(it[KEY_SKIP_MS] ?: DEFAULT_SKIP_MS)
    }

    suspend fun setSkipIncrementMs(ms: Long) {
        context.playbackDataStore.edit { it[KEY_SKIP_MS] = com.velastudio.teltv.player.SeekSteps.normalize(ms) }
    }

    val fastModeEnabled: Flow<Boolean> = context.playbackDataStore.data.map {
        it[KEY_FAST_MODE] ?: false
    }

    suspend fun setFastModeEnabled(enabled: Boolean) {
        context.playbackDataStore.edit { it[KEY_FAST_MODE] = enabled }
    }


    val showPinnedVideos: Flow<Boolean> = context.playbackDataStore.data.map {
        it[KEY_SHOW_PINNED] ?: true
    }

    suspend fun setShowPinnedVideos(enabled: Boolean) {
        context.playbackDataStore.edit { it[KEY_SHOW_PINNED] = enabled }
    }

    val aspectRatio4x3: Flow<Int> = context.playbackDataStore.data.map {
        it[KEY_ASPECT_RATIO_4X3] ?: 0
    }

    suspend fun setAspectRatio4x3(mode: Int) {
        context.playbackDataStore.edit { it[KEY_ASPECT_RATIO_4X3] = mode }
    }

    private fun subtitleSyncKey(videoKey: String, subtitleId: String) =
        stringPreferencesKey(SubtitleSelectionPolicy.syncStorageKey(videoKey, subtitleId))

    /** Downloaded-subtitle default, overridden by the saved correction for this exact video/subtitle. */
    suspend fun getSubtitleSync(videoKey: String, subtitleId: String): SubtitleSync =
        SubtitleTiming.forDownloadedSubtitle(context.playbackDataStore.data.first()[subtitleSyncKey(videoKey, subtitleId)])

    suspend fun setSubtitleSync(videoKey: String, subtitleId: String, sync: SubtitleSync) {
        context.playbackDataStore.edit {
            // Keep identity too: Reset is an explicit exception to the automatic x0.959 default.
            it[subtitleSyncKey(videoKey, subtitleId)] = SubtitleTiming.encode(sync)
        }
    }
}
