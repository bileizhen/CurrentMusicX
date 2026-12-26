package io.github.currencortex.music.feature.lyrics.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.currencortex.music.core.media.DockAudioLevel
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class GlowLifecycleTest {
    @get:Rule val compose = createComposeRule()

    @Test fun pauseReleasesMeterBeforeAnotherFrameAndResumeRestoresIt() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        val meter = DockAudioLevel()
        val playing = mutableStateOf(true)
        compose.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                rememberLyricsRhythmGlow(meter, active = true, playing = playing.value)
            }
        }
        compose.runOnIdle {
            assertTrue(meter.enabled)
            owner.lifecycle.currentState = Lifecycle.State.CREATED
            assertFalse(meter.enabled)
            owner.lifecycle.currentState = Lifecycle.State.RESUMED
        }
        compose.runOnIdle {
            assertTrue(meter.enabled)
            playing.value = false
        }
        compose.runOnIdle { assertFalse(meter.enabled) }
    }
}
