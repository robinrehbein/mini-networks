package com.mininetworks.game.ui

import android.graphics.Paint
import android.graphics.RectF

/**
 * Optical vertical centring using [Paint.FontMetrics], so labels sit centred inside pills, chips and buttons across
 * every font, script and text scale instead of relying on a magic `textSize * 0.35f` offset.
 */
object TextCenter {
    private val metrics = ThreadLocal.withInitial { Paint.FontMetrics() }

    /** Baseline Y that centres a single line drawn with [paint] vertically around [centerY]. */
    fun baseline(centerY: Float, paint: Paint): Float {
        val fm = metrics.get()!!
        paint.getFontMetrics(fm)
        return centerY - (fm.ascent + fm.descent) / 2f
    }

    /** Baseline Y that centres a single line drawn with [paint] vertically inside [rect]. */
    fun baseline(rect: RectF, paint: Paint): Float = baseline(rect.centerY(), paint)

    /**
     * Baseline Y of the first line in a block of [lineCount] lines spaced [lineStep] apart, centred vertically around
     * [centerY]. For `lineCount == 1` this matches [baseline].
     */
    fun firstBaseline(centerY: Float, paint: Paint, lineCount: Int, lineStep: Float): Float {
        val span = (lineCount - 1).coerceAtLeast(0) * lineStep
        return baseline(centerY - span / 2f, paint)
    }
}
