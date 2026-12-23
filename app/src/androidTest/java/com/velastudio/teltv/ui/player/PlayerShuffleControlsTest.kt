package com.velastudio.teltv.ui.player

import android.content.pm.ActivityInfo
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PlayerShuffleControlsTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun dpadTogglesShuffleInBothDirectionsWithoutAdvancingOrChangingAutoplay() {
        compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        compose.waitForIdle()
        var toggledShuffle = 0
        var toggledAutoplay = 0
        var next = 0
        compose.setContent {
            PlayerOverlay(true, { toggledShuffle++ }, { toggledAutoplay++ }, { next++ })
        }
        val nextButton = compose.onNodeWithContentDescription("Next Episode")
        val shuffleOff = compose.onNodeWithText("Shuffle: OFF")
        val shuffleOn = compose.onNodeWithText("Shuffle: ON")
        val autoplay = compose.onNodeWithText("Autoplay: ON")
        nextButton.assertIsDisplayed().performSemanticsAction(SemanticsActions.RequestFocus) { it() }
        nextButton.press(Key.DirectionRight)
        shuffleOff.assertIsDisplayed().assertIsFocused()
        assertUnclipped("Shuffle: OFF")
        assertUnclipped("Autoplay: ON")
        capture("player-shuffle-off.png")
        shuffleOff.press(Key.DirectionCenter)
        shuffleOn.assertIsDisplayed().assertIsFocused()
        shuffleOn.press(Key.DirectionRight)
        autoplay.assertIsDisplayed().assertIsFocused()
        assertUnclipped("Shuffle: ON")
        assertUnclipped("Autoplay: ON")
        capture("player-shuffle-on.png")
        autoplay.press(Key.DirectionLeft)
        shuffleOn.assertIsFocused().press(Key.DirectionCenter)
        shuffleOff.assertIsDisplayed().assertIsFocused()
        compose.runOnIdle {
            assertEquals(2, toggledShuffle)
            assertEquals(0, next)
            assertEquals(0, toggledAutoplay)
        }
    }

    @Test fun doesNotOfferShuffleWithoutATelegramFolder() {
        compose.setContent { PlayerOverlay(false, {}, {}, {}) }
        compose.onNodeWithText("Shuffle:", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Autoplay: ON").assertExists()
    }

    private fun SemanticsNodeInteraction.press(key: Key) = performKeyInput { keyDown(key); keyUp(key) }

    private fun assertUnclipped(label: String) {
        compose.onNodeWithText(label, useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { getResults ->
                val results = mutableListOf<TextLayoutResult>()
                assertTrue("No text layout for $label", getResults(results))
                assertFalse("Clipped control label: $label", results.single().hasVisualOverflow)
            }
    }

    private fun capture(filename: String) {
        compose.waitForIdle()
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        Thread.sleep(250)
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("screencap -p /sdcard/Download/$filename")
        ParcelFileDescriptor.AutoCloseInputStream(pfd).use { it.readBytes() }
    }

    @Composable
    private fun PlayerOverlay(canShuffle: Boolean, shuffleToggled: () -> Unit, autoPlay: () -> Unit, next: () -> Unit) {
        var shuffle by remember { mutableStateOf(false) }
        androidx.tv.material3.MaterialTheme {
            PlaybackControlsOverlay(
                title = "A Telegram episode", isPlaying = true, currentPositionMs = 1_000L,
                durationMs = 50_000L, skipIncrementMs = 10_000L, visible = true,
                onPlayPause = {}, onSkipBack = {}, onSkipForward = {}, onPlayPrevious = {},
                onPlayNext = next, shuffleEnabled = shuffle,
                onToggleShuffle = if (canShuffle) {{ shuffle = !shuffle; shuffleToggled() }} else null,
                onOpenTracks = {}, onCycleAspectRatio = {}, onOpenExternal = null,
                autoPlayNext = true, onToggleAutoPlay = autoPlay,
            )
        }
    }
}
