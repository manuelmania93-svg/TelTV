package com.velastudio.teltv.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.velastudio.teltv.data.model.MediaItem
import com.velastudio.teltv.data.model.SourceType
import com.velastudio.teltv.data.repository.ChannelVideoRepository
import com.velastudio.teltv.telegram.VideoMessagesResult
import com.velastudio.teltv.util.DeviceCapabilities
import com.velastudio.teltv.util.HybridEpisodeMatcher
import com.velastudio.teltv.util.findNextFolderEpisode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FolderNextEpisodeTest {
    // Topic aliases under the same parent group must not share a playback queue.
    private val topic = -100123456789000001L
    private val otherTopic = topic - 1

    private fun row(scope: Long, id: Long, position: Int, title: String) = VideoIndexEntity(
        mediaId = "tg:$scope:$id", chatId = scope, messageId = id, position = position,
        title = title, subtitle = null, category = null, durationMs = null, sizeBytes = null,
        thumbnailFileId = null, streamUrl = "", addedAtEpochSec = 0L,
    )

    private fun database() = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext,
        TelTvDatabase::class.java,
    ).build()

    @Test fun usesPostOrderInsteadOfTitleMatchOrBrowsePosition() = runBlocking {
        val db = database()
        try {
            val dao = db.videoIndexDao()
            val current = row(topic, 100, 4, "Yu-Gi-Oh! [Duel Monsters] S01E01")
            val immediate = row(topic, 110, 2, "The next video")
            val titleMatch = row(topic, 130, 0, "Yu-Gi-Oh! [GX] S01E02")
            val outOfScope = row(otherTopic, 105, 0, "Yu-Gi-Oh! [Duel Monsters] S01E02")
            val older = row(topic, 90, 3, "Older file")
            dao.insertAll(listOf(outOfScope, titleMatch, older, current, immediate))
            val noRefresh: suspend (Long) -> Unit = { error("Cached successor must not refresh") }
            assertEquals(immediate, findNextFolderEpisode(current, dao, noRefresh))
            assertEquals(titleMatch, findNextFolderEpisode(immediate, dao, noRefresh))
        } finally {
            db.close()
        }
    }

    @Test fun refreshesOnlyTheCurrentTopicAndStopsAtItsEnd() = runBlocking {
        val db = database()
        try {
            val dao = db.videoIndexDao()
            val current = row(topic, 100, 1, "Yu-Gi-Oh! S01E01")
            val newPost = row(topic, 110, 0, "A newer post")
            dao.insertAll(listOf(current, row(otherTopic, 120, 0, "Yu-Gi-Oh! S01E02")))
            val refreshes = mutableListOf<Long>()
            assertEquals(newPost, findNextFolderEpisode(current, dao) { scope ->
                refreshes.add(scope)
                dao.insertAll(listOf(newPost))
            })
            assertEquals(listOf(topic), refreshes)
            assertNull(findNextFolderEpisode(newPost, dao) { scope -> refreshes.add(scope) })
            assertEquals(listOf(topic, topic), refreshes)
        } finally {
            db.close()
        }
    }

    @Test fun previousInvertsNextWithinTopicEvenWhenTitlesSuggestTheWrongSeries() = runBlocking {
        val db = database()
        try {
            val dao = db.videoIndexDao()
            val wrongSeries = row(topic, 70, 0, "Yu-Gi-Oh! [GX] S01E01")
            val immediate = row(topic, 90, 4, "The previous video")
            val current = row(topic, 100, 2, "Yu-Gi-Oh! [Duel Monsters] S01E02")
            val outOfScope = row(otherTopic, 95, 1, "Yu-Gi-Oh! [Duel Monsters] S01E01")
            val newerWrongSeries = row(topic, 130, 3, "Yu-Gi-Oh! [GX] S01E01")
            dao.insertAll(listOf(wrongSeries, immediate, current, outOfScope, newerWrongSeries))
            db.channelSyncStateDao().upsert(ChannelSyncStateEntity(chatId = topic, fullyLoaded = true))
            val repo = repository(db) { _, _, _ -> error("No Telegram fetch expected") }

            // Reproduce the old wrong-series selection with the same cached folder contents.
            assertEquals(wrongSeries, HybridEpisodeMatcher.findPrevious(current, dao))
            assertEquals(immediate, repo.findPreviousFolderEpisode(current))
            assertEquals(current, findNextFolderEpisode(immediate, dao) { error("Cached successor must not refresh") })
            assertEquals(wrongSeries, repo.findPreviousFolderEpisode(immediate))
            assertNull(repo.findPreviousFolderEpisode(wrongSeries))
        } finally {
            db.close()
        }
    }

    @Test fun previousLoadsAnOlderPageAtCacheBoundaryAndStopsAtTheOldestPost() = runBlocking {
        val db = database()
        try {
            val dao = db.videoIndexDao()
            val current = row(topic, 100, 0, "Current video")
            val oldest = row(topic, 90, 1, "Older post")
            dao.insertAll(listOf(current, row(otherTopic, 95, 0, "Video in a different topic")))
            db.channelSyncStateDao().upsert(ChannelSyncStateEntity(
                chatId = topic, oldestLoadedMessageId = current.messageId, itemCount = 1,
            ))
            val fetches = mutableListOf<Pair<Long, Long>>()
            val repo = repository(db) { scope, cursor, _ ->
                fetches += scope to cursor
                when (cursor) {
                    current.messageId -> VideoMessagesResult(listOf(MediaItem(
                        id = oldest.mediaId, sourceType = SourceType.TELEGRAM,
                        title = oldest.title, streamUrl = oldest.streamUrl,
                        addedAtEpochSec = oldest.addedAtEpochSec,
                    )), oldest.messageId)
                    oldest.messageId -> VideoMessagesResult(emptyList(), 0L)
                    else -> error("Unexpected cursor: $cursor")
                }
            }

            assertEquals(oldest, repo.findPreviousFolderEpisode(current))
            assertNull(repo.findPreviousFolderEpisode(oldest))
            assertNull(repo.findPreviousFolderEpisode(oldest))
            assertEquals(listOf(topic to current.messageId, topic to oldest.messageId), fetches)
        } finally {
            db.close()
        }
    }

    private fun repository(
        db: TelTvDatabase,
        fetch: suspend (Long, Long, Int) -> VideoMessagesResult,
    ) = ChannelVideoRepository(
        fetch, db.videoIndexDao(), db.channelSyncStateDao(),
        DeviceCapabilities.Profile(true, 40, 10, 3, 1024, 200, 450),
    )
}
