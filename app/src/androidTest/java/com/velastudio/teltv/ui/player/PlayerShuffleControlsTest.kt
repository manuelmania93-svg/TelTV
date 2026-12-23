package com.velastudio.teltv.ui.player

import android.content.pm.ActivityInfo
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PlayerShuffleControlsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun dpadReachesShuffleBetweenNextAndAutoplayAndActivatesOnlyShuffle() {
        compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        compose.waitForIdle()
        var shuffled = 0
        var toggledAutoplay = 0
        var next = 0
        compose.setContent { PlayerOverlay({ shuffled++ }, { toggledAutoplay++ }, { next++ }) }
        val nextButton = compose.onNodeWithContentDescription("Next Episode")
        val shuffle = compose.onNodeWithContentDescription("Shuffle random episode")
        val autoplay = compose.onNodeWithText("Autoplay: ON")
        nextButton.assertIsDisplayed().performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        nextButton.performKeyInput { keyDown(Key.DirectionRight); keyUp(Key.DirectionRight) }
        shuffle.assertIsDisplayed().assertIsFocused()
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(250)
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("screencap -p /sdcard/Download/player-folder-shuffle.png")
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
        shuffle.performKeyInput { keyDown(Key.DirectionCenter); keyUp(Key.DirectionCenter) }
        compose.runOnIdle {
            assertEquals(1, shuffled)
            assertEquals(0, next)
            assertEquals(0, toggledAutoplay)
        }
        shuffle.performKeyInput { keyDown(Key.DirectionRight); keyUp(Key.DirectionRight) }
        autoplay.assertIsDisplayed().assertIsFocused()
    }

    @Test fun doesNotOfferShuffleWithoutAFolderCallback() {
        compose.setContent { PlayerOverlay(null, {}, {}) }
        compose.onNodeWithContentDescription("Shuffle random episode").assertDoesNotExist()
        compose.onNodeWithText("Autoplay: ON").assertExists()
    }

    @Composable
    private fun PlayerOverlay(shuffle: (() -> Unit)?, autoPlay: () -> Unit, next: () -> Unit) {
        androidx.tv.material3.MaterialTheme {
            PlaybackControlsOverlay(
                title = "A Telegram episode", isPlaying = true, currentPositionMs = 1_000L,
                durationMs = 50_000L, skipIncrementMs = 10_000L, visible = true,
                onPlayPause = {}, onSkipBack = {}, onSkipForward = {}, onPlayPrevious = {},
                onPlayNext = next, onShuffleEpisode = shuffle, onOpenTracks = {},
                onCycleAspectRatio = {}, onOpenExternal = null, autoPlayNext = true, onToggleAutoPlay = autoPlay,
            )
        }
    }
}
