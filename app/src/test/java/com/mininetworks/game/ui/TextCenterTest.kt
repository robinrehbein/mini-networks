package com.mininetworks.game.ui

import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Optical vertical centring using [Paint.FontMetrics], so labels sit centred inside pills, chips and buttons across
 * fonts and text scales.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TextCenterTest {
    @Test
    fun centersSingleLineUsingFontMetrics() {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT_BOLD
            textSize = 42f
        }
        val cy = 120f
        val baseline = TextCenter.baseline(cy, paint)
        val fm = paint.fontMetrics
        // Midpoint between ascent and descent equals the requested vertical centre.
        assertEquals(cy, baseline + (fm.ascent + fm.descent) / 2f, 0.01f)
        // Convenience RectF overload gives the same baseline.
        val rect = RectF(10f, cy - 30f, 200f, cy + 30f)
        assertEquals(baseline, TextCenter.baseline(rect, paint), 0.01f)
    }

    @Test
    fun centersMultiLineBlockSymmetrically() {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.DEFAULT
            textSize = 30f
        }
        val cy = 200f
        val step = 39f
        val first = TextCenter.firstBaseline(cy, paint, lineCount = 2, lineStep = step)
        val fm = paint.fontMetrics
        val top = first + fm.ascent
        val bottom = (first + step) + fm.descent
        assertEquals(cy, (top + bottom) / 2f, 0.01f)
        assertEquals(TextCenter.baseline(cy, paint), TextCenter.firstBaseline(cy, paint, 1, step), 0.01f)
    }

    @Test
    fun tracksFontSizeChanges() {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.textSize = 18f
        val smallShift = TextCenter.baseline(100f, paint) - 100f
        paint.textSize = 72f
        val largeShift = TextCenter.baseline(100f, paint) - 100f
        assertTrue("larger text shifts baseline further below center", largeShift > smallShift * 2f)
    }
}
