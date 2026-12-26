package io.github.currencortex.music.ui.component

import android.graphics.Color as AndroidColor
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.currencortex.music.data.settings.AppearanceSettings
import io.github.currencortex.music.ui.theme.LeiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class HighApiDockSurfaceIsolationTest {
    @get:Rule val compose = createComposeRule()

    @Test fun siblingDockSurfacesRenderIndependentContentsWithBlurEnabled() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        val icons = listOf(Icons.Filled.Home, Icons.Filled.Search, Icons.Filled.Settings)
        val labels = listOf("首页", "发现", "设置")
        val shape = RoundedCornerShape(30.dp)
        compose.setContent {
            LeiTheme(AppearanceSettings()) {
                HighApiFloatingNavigation(
                    selectedIndex = 0,
                    labels = labels,
                    icons = icons,
                    onSelect = {},
                    blur = true,
                    glass = true,
                    content = { Box(Modifier.fillMaxSize().background(Color.Black)) },
                    overlay = {
                        val surface = LocalMusicDockSurface.current
                        Column(
                            modifier = Modifier.align(Alignment.CenterEnd).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            surface(Modifier.size(60.dp, 80.dp).testTag("capsule_top"), { shape }) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(32.dp).background(Color.Red))
                                }
                            }
                            surface(Modifier.size(60.dp, 80.dp).testTag("capsule_middle"), { shape }) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(32.dp).background(Color.Green))
                                }
                            }
                            surface(Modifier.size(60.dp, 80.dp).testTag("capsule_bottom"), { shape }) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(32.dp).background(Color.Blue))
                                }
                            }
                        }
                    },
                )
            }
        }
        compose.waitForIdle()

        val topCenter = sampleCenterPixel("capsule_top")
        val middleCenter = sampleCenterPixel("capsule_middle")
        val bottomCenter = sampleCenterPixel("capsule_bottom")

        assertTrue(
            "Top capsule should render red, got #${Integer.toHexString(topCenter)}",
            AndroidColor.red(topCenter) > 200 && AndroidColor.green(topCenter) < 60 && AndroidColor.blue(topCenter) < 60,
        )
        assertTrue(
            "Middle capsule should render green, got #${Integer.toHexString(middleCenter)}",
            AndroidColor.green(middleCenter) > 200 && AndroidColor.red(middleCenter) < 60 && AndroidColor.blue(middleCenter) < 60,
        )
        assertTrue(
            "Bottom capsule should render blue, got #${Integer.toHexString(bottomCenter)}",
            AndroidColor.blue(bottomCenter) > 200 && AndroidColor.red(bottomCenter) < 60 && AndroidColor.green(bottomCenter) < 60,
        )
    }

    @Test fun unifiedMusicDockUsesDedicatedUnifiedDockSurface() {
        var unifiedSurfaceCalls = 0
        var genericSurfaceCalls = 0
        compose.setContent {
            LeiTheme(AppearanceSettings()) {
                CompositionLocalProvider(
                    LocalMusicDockSurface provides { modifier, _, body ->
                        genericSurfaceCalls++
                        Box(modifier) { body() }
                    },
                    LocalMusicUnifiedDockSurface provides { modifier, _, body ->
                        unifiedSurfaceCalls++
                        Box(modifier) { body() }
                    },
                ) {
                    UnifiedMusicDock(
                        expanded = true,
                        visible = true,
                        miniPresent = true,
                        navigationInteractive = true,
                        mini = { Box(Modifier.size(20.dp)) },
                        navigation = { Box(it.size(20.dp)) },
                    )
                }
            }
        }
        compose.waitForIdle()
        assertTrue("UnifiedMusicDock should use LocalMusicUnifiedDockSurface", unifiedSurfaceCalls > 0)
        assertEquals("UnifiedMusicDock should not fall back when unified surface is provided", 0, genericSurfaceCalls)
    }

    @Test fun selectedAvatarTabPreservesFullColorInsideSideWaterDrop() {
        assumeTrue(Build.VERSION.SDK_INT >= 33)
        val icons = listOf(Icons.Filled.Person, Icons.Filled.Home, Icons.Filled.Search, Icons.Filled.Settings)
        val labels = listOf("我的", "首页", "发现", "设置")
        compose.setContent {
            LeiTheme(AppearanceSettings()) {
                HighApiFloatingNavigation(
                    selectedIndex = 0,
                    labels = labels,
                    icons = icons,
                    onSelect = {},
                    blur = true,
                    glass = true,
                    content = { Box(Modifier.fillMaxSize().background(Color.Black)) },
                    overlay = {
                        Box(Modifier.align(Alignment.CenterEnd).padding(12.dp).height(330.dp)) {
                            DuoSideRail(
                                selected = 0,
                                labels = labels,
                                icons = icons,
                                onSelect = {},
                                compact = true,
                                avatarTabIndex = 0,
                                avatarContent = {
                                    Box(Modifier.size(32.dp).clip(CircleShape).background(Color(0xFF00E676)))
                                },
                                bottomContent = { compactPlayer, densePlayer ->
                                    assertTrue("Short landscape rail should request compact player", compactPlayer)
                                    assertTrue("Short landscape rail should request dense player", densePlayer)
                                    val surface = LocalMusicDockSurface.current
                                    val shape = RoundedCornerShape(26.dp)
                                    surface(Modifier.fillMaxWidth().height(124.dp).testTag("dense_bottom_capsule"), { shape }) {
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            Box(Modifier.size(28.dp).background(Color.Blue))
                                        }
                                    }
                                },
                            )
                        }
                    },
                )
            }
        }
        compose.waitForIdle()

        val avatarCenter = sampleCenterPixel("side_water_drop")
        assertTrue(
            "Selected avatar inside side waterdrop should stay green, got #${Integer.toHexString(avatarCenter)}",
            AndroidColor.green(avatarCenter) > 150 && AndroidColor.green(avatarCenter) > AndroidColor.red(avatarCenter) + 60,
        )

        val topBounds = compose.onNodeWithTag("wide_navigation").getUnclippedBoundsInRoot()
        val bottomBounds = compose.onNodeWithTag("dense_bottom_capsule").getUnclippedBoundsInRoot()
        assertTrue(
            "Top navigation (${topBounds.bottom}) must not overlap bottom dense player (${bottomBounds.top})",
            topBounds.bottom <= bottomBounds.top,
        )
    }

    private fun sampleCenterPixel(tag: String): Int {
        val bitmap = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
        return bitmap.getPixel(bitmap.width / 2, bitmap.height / 2)
    }
}
