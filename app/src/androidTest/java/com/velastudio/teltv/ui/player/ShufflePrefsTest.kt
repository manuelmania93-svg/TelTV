package com.velastudio.teltv.ui.player

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ShufflePrefsTest {
    @Test fun shuffleIsPersistedIndependentlyOfAutoplay() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = PlaybackPrefs(context)
        val previousShuffle = prefs.shuffleEnabled.first()
        val previousAutoPlay = prefs.autoPlayEnabled.first()
        try {
            prefs.setAutoPlayEnabled(false)
            prefs.setShuffleEnabled(true)
            val reopened = PlaybackPrefs(context)
            assertTrue(reopened.shuffleEnabled.first())
            assertFalse(reopened.autoPlayEnabled.first())
            reopened.setAutoPlayEnabled(true)
            assertTrue(prefs.shuffleEnabled.first())
            reopened.setShuffleEnabled(false)
            val reopenedAgain = PlaybackPrefs(context)
            assertFalse(reopenedAgain.shuffleEnabled.first())
            assertTrue(reopenedAgain.autoPlayEnabled.first())
        } finally {
            prefs.setShuffleEnabled(previousShuffle)
            prefs.setAutoPlayEnabled(previousAutoPlay)
        }
    }
}
