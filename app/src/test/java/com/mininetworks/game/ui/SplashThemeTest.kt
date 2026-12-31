package com.mininetworks.game.ui

import android.content.pm.PackageManager
import android.os.Build
import com.mininetworks.game.MainActivity
import com.mininetworks.game.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The app theme gives the splash screen a light sage brand background leading into the menu instead of the system's
 * dark grey default, on both Android 12+ (windowSplashScreenBackground) and API 26-30 (windowBackground).
 */
@RunWith(RobolectricTestRunner::class)
class SplashThemeTest {
    private fun appThemeRes(): Int {
        val app = RuntimeEnvironment.getApplication()
        val info = app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
        return info.theme
    }

    @Test
    @Config(sdk = [28])
    fun preAndroid12UsesBrandWindowBackground() {
        val app = RuntimeEnvironment.getApplication()
        val theme = appThemeRes()
        assertNotEquals("manifest must use a dedicated app theme", android.R.style.Theme_Material_NoActionBar_Fullscreen, theme)
        val expectedBg = app.getColor(R.color.splash_background)
        val styled = app.theme.apply { applyStyle(theme, true) }
        val attrs = styled.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))
        try {
            val color = attrs.getColor(0, 0)
            assertEquals("windowBackground matches the menu backdrop", expectedBg, color)
        } finally {
            attrs.recycle()
        }
    }

    @Test
    @Config(sdk = [34])
    fun android12PlusSetsSplashScreenAttributes() {
        assertTrue(Build.VERSION.SDK_INT >= 31)
        val app = RuntimeEnvironment.getApplication()
        val theme = appThemeRes()
        val expectedBg = app.getColor(R.color.splash_background)
        val expectedIconBg = app.getColor(R.color.brand_indigo)
        val styled = app.theme.apply { applyStyle(theme, true) }
        val attrs = styled.obtainStyledAttributes(
            intArrayOf(
                android.R.attr.windowSplashScreenBackground,
                android.R.attr.windowSplashScreenIconBackgroundColor,
                android.R.attr.windowBackground,
            ),
        )
        try {
            assertEquals("windowSplashScreenBackground", expectedBg, attrs.getColor(0, 0))
            assertEquals("windowSplashScreenIconBackgroundColor", expectedIconBg, attrs.getColor(1, 0))
            assertEquals("windowBackground", expectedBg, attrs.getColor(2, 0))
        } finally {
            attrs.recycle()
        }
    }

    @Test
    @Config(sdk = [34], qualifiers = "night")
    fun darkModeKeepsLightSageSplashBackground() {
        val app = RuntimeEnvironment.getApplication()
        val theme = appThemeRes()
        val expectedBg = app.getColor(R.color.splash_background)
        val styled = app.theme.apply { applyStyle(theme, true) }
        val attrs = styled.obtainStyledAttributes(
            intArrayOf(android.R.attr.windowSplashScreenBackground, android.R.attr.windowBackground),
        )
        try {
            assertEquals("dark mode splash matches the light menu", expectedBg, attrs.getColor(0, 0))
            assertEquals("dark mode windowBackground matches the light menu", expectedBg, attrs.getColor(1, 0))
        } finally {
            attrs.recycle()
        }
    }
}
