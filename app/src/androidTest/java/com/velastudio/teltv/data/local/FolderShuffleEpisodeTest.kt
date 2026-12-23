package com.velastudio.teltv.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.velastudio.teltv.data.model.MediaItem
import com.velastudio.teltv.data.model.SourceType
import com.velastudio.teltv.data.repository.ChannelVideoRepository
import com.velastudio.teltv.data.repository.TelegramEpisodeKey
import com.velastudio.teltv.telegram.VideoMessagesResult
import com.velastudio.teltv.util.DeviceCapabilities
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FolderShuffleEpisodeTest {
    private val topic = -100123456789000001L
    private val siblingTopic = topic - 1
    private val current = episode(topic, 100)
    private val origin = requireNotNull(TelegramEpisodeKey.parse(current.mediaId))

    @Test fun selectsOnlyOtherVideosFromTheCurrentTopic() = runBlocking {
        withDatabase { db ->
            val allowed = listOf(episode(topic, 90), episode(topic, 120))
            db.videoIndexDao().insertAll(allowed + listOf(current, episode(siblingTopic, 95), episode(-1001234567890L, 130)))
            val repo = repository(db) { _, _, _ -> error("Must use the already indexed folder") }
            repeat(24) {
                val picked = repo.findRandomFolderEpisode(origin)
                assertTrue(allowed.any { it == picked })
            }
        }
    }

    @Test fun oneEpisodeInThisTopicDoesNotReplayOrUseTheSiblingTopic() = runBlocking {
        withDatabase { db ->
            db.videoIndexDao().insertAll(listOf(current, episode(siblingTopic, 95)))
            db.channelSyncStateDao().upsert(ChannelSyncStateEntity(chatId = topic, fullyLoaded = true))
            val repo = repository(db) { _, _, _ -> error("Fully indexed folder must not need a fetch") }
            assertNull(repo.findRandomFolderEpisode(origin))
        }
    }

    @Test fun uncachedCurrentVideoUsesOnePageOfItsOwnTopic() = runBlocking {
        withDatabase { db ->
            val alternative = episode(topic, 90)
            db.videoIndexDao().insertAll(listOf(episode(siblingTopic, 95)))
            val requests = mutableListOf<Pair<Long, Long>>()
            val repo = repository(db) { scope, cursor, _ ->
                requests += scope to cursor
                VideoMessagesResult(listOf(current, alternative).map { row ->
                    MediaItem(id = row.mediaId, title = row.title, sourceType = SourceType.TELEGRAM,
                        streamUrl = row.streamUrl, addedAtEpochSec = row.addedAtEpochSec)
                }, alternative.messageId)
            }
            assertEquals(alternative.mediaId, repo.findRandomFolderEpisode(origin)?.mediaId)
            assertEquals(listOf(topic to 0L), requests)
        }
    }

    @Test fun nonTelegramAndMalformedMediaIdsCannotSupplyAFolder() {
        assertNull(TelegramEpisodeKey.parse("local:100:200"))
        assertNull(TelegramEpisodeKey.parse("tg:100"))
        assertNull(TelegramEpisodeKey.parse("tg:0:200"))
        assertEquals(topic, origin.chatId)
    }

    private fun episode(scope: Long, id: Long) = VideoIndexEntity(
        mediaId = "tg:$scope:$id", chatId = scope, messageId = id, position = 0,
        title = "Episode $id", subtitle = null, category = null, durationMs = null, sizeBytes = null,
        thumbnailFileId = null, streamUrl = "tdlib://file/$id", addedAtEpochSec = 0L,
    )

    private suspend fun withDatabase(test: suspend (TelTvDatabase) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, TelTvDatabase::class.java,
        ).build()
        try {
            test(db)
        } finally {
            db.close()
        }
    }

    private fun repository(db: TelTvDatabase, fetch: suspend (Long, Long, Int) -> VideoMessagesResult) =
        ChannelVideoRepository(fetch, db.videoIndexDao(), db.channelSyncStateDao(),
            DeviceCapabilities.Profile(true, 40, 10, 3, 1024, 200, 450))
}
