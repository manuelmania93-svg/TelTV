package com.velastudio.teltv.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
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
}
