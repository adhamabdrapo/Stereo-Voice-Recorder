package com.revapps.stereorecorder

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

open class WaveformView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    // Appearance
    private val paintL = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (isNightMode()) Color.WHITE else Color.BLACK
        style = Paint.Style.FILL
    }
    private val paintR = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = paintL.color
        style = Paint.Style.FILL
        alpha = 180 // slightly dimmer to differentiate
    }

    // Data (stereo)
    private val spikesL = ArrayList<RectF>()
    private val spikesR = ArrayList<RectF>()
    private val ampsL = ArrayList<Float>() // normalized 0..1
    private val ampsR = ArrayList<Float>() // normalized 0..1

    // Bar geometry (in dp) - refined for sleek, non-blocky appearance
    private var barWidth = 3f * resources.displayMetrics.density
    private var barGap = 2f * resources.displayMetrics.density
    private var barRadius = 1.5f * resources.displayMetrics.density
    private var minBarHeightPx = 3f * resources.displayMetrics.density
    private var lanesGapPx = 4f * resources.displayMetrics.density // gap between top/bottom lanes

    // Sensitivity controls - balanced so normal speaking doesn't peak or clip
    private var gain = 0.8f
    private var curve = 1.0f

    // State
    private var viewW = 0f
    private var viewH = 0f
    private var maxBars = 0
    private var paused = false

    private fun isNightMode(): Boolean {
        val nightMask = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return nightMask == Configuration.UI_MODE_NIGHT_YES
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        viewW = w.toFloat()
        viewH = h.toFloat()
        maxBars = max(1, (viewW / (barWidth + barGap)).toInt())
        rebuildSpikes()
    }

    // Smoothed values for fluid wave motion
    private var smoothedL = 0f
    private var smoothedR = 0f

    // MONO: mirrors to both lanes
    fun addAmplitude(amp: Float) {
        addStereoAmplitude(amp, amp)
    }

    // STEREO: feed left/right peaks (0..32767 each)
    fun addStereoAmplitude(ampLeft: Float, ampRight: Float) {
        if (paused) return

        if (viewW <= 0f && width > 0) {
            viewW = width.toFloat()
            viewH = height.toFloat()
            maxBars = max(1, (viewW / (barWidth + barGap)).toInt())
        }

        val targetL = map(ampLeft)
        val targetR = map(ampRight)

        // Fluid smoothing to prevent harsh blocky transitions
        val smoothingFactor = 0.5f
        smoothedL += smoothingFactor * (targetL - smoothedL)
        smoothedR += smoothingFactor * (targetR - smoothedR)

        ampsL.add(smoothedL)
        ampsR.add(smoothedR)

        if (maxBars > 0) {
            while (ampsL.size > maxBars) ampsL.removeAt(0)
            while (ampsR.size > maxBars) ampsR.removeAt(0)
        }

        rebuildSpikes()
        postInvalidate()
    }

    private fun map(amp: Float): Float {
        var n = (amp / 32767f) * gain
        n = n.coerceIn(0f, 1f)
        val mapped = when {
            curve == 1f -> n
            curve == 0.5f -> sqrt(n)
            else -> n.toDouble().pow(curve.toDouble()).toFloat()
        }
        return mapped.coerceIn(0f, 1f)
    }

    private fun rebuildSpikes() {
        spikesL.clear()
        spikesR.clear()
        if (viewW <= 0f || viewH <= 0f) {
            if (width > 0 && height > 0) {
                viewW = width.toFloat()
                viewH = height.toFloat()
                maxBars = max(1, (viewW / (barWidth + barGap)).toInt())
            } else {
                return
            }
        }

        val halfH = (viewH - lanesGapPx) / 2f
        val topLaneTop = 0f
        val bottomLaneTop = halfH + lanesGapPx

        val size = min(ampsL.size, ampsR.size)
        val startIndex = max(0, size - maxBars)
        val sliceL = ampsL.subList(startIndex, size)
        val sliceR = ampsR.subList(startIndex, size)

        var xRight = viewW
        for (i in sliceL.indices.reversed()) {
            val nl = sliceL[i]
            val nr = sliceR[i]

            val maxLaneHeight = halfH * 0.85f
            val barHL = max(minBarHeightPx, nl * maxLaneHeight)
            val barHR = max(minBarHeightPx, nr * maxLaneHeight)

            val left = xRight - barWidth
            val right = xRight

            // Top lane (Left)
            val topL = topLaneTop + (halfH - barHL) / 2f
            val bottomL = topL + barHL
            spikesL.add(RectF(left, topL, right, bottomL))

            // Bottom lane (Right)
            val topR = bottomLaneTop + (halfH - barHR) / 2f
            val bottomR = topR + barHR
            spikesR.add(RectF(left, topR, right, bottomR))

            xRight -= (barWidth + barGap)
            if (xRight < 0) break
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val waveColor = if (isNightMode()) Color.WHITE else Color.BLACK
        paintL.color = waveColor
        paintR.color = waveColor
        paintR.alpha = 180

        if (spikesL.isEmpty() && spikesR.isEmpty() && viewW > 0f && viewH > 0f) {
            // Draw clean baseline idle bars so the wave area is active
            val halfH = (viewH - lanesGapPx) / 2f
            val topL = (halfH - minBarHeightPx) / 2f
            val topR = halfH + lanesGapPx + (halfH - minBarHeightPx) / 2f
            var xRight = viewW
            while (xRight >= 0) {
                val left = xRight - barWidth
                val right = xRight
                canvas.drawRoundRect(left, topL, right, topL + minBarHeightPx, barRadius, barRadius, paintL)
                canvas.drawRoundRect(left, topR, right, topR + minBarHeightPx, barRadius, barRadius, paintR)
                xRight -= (barWidth + barGap)
            }
            return
        }

        for (r in spikesL) canvas.drawRoundRect(r, barRadius, barRadius, paintL)
        for (r in spikesR) canvas.drawRoundRect(r, barRadius, barRadius, paintR)
    }

    // Keeps legacy signature (returns the left channel's amps copy)
    fun clear(): ArrayList<Float> {
        val copy = ArrayList(ampsL)
        ampsL.clear()
        ampsR.clear()
        spikesL.clear()
        spikesR.clear()
        smoothedL = 0f
        smoothedR = 0f
        invalidate()
        return copy
    }

    // Public controls
    fun setPaused(p: Boolean) { paused = p }
    fun setGain(g: Float) { gain = g }
    fun setCurve(c: Float) { curve = c.coerceAtLeast(0.1f) }
    fun setMinBarHeightDp(dp: Float) { minBarHeightPx = dp * resources.displayMetrics.density }
    fun setBarStyle(widthDp: Float, gapDp: Float, radiusDp: Float, lanesGapDp: Float = 4f) {
        barWidth = widthDp * resources.displayMetrics.density
        barGap = gapDp * resources.displayMetrics.density
        barRadius = radiusDp * resources.displayMetrics.density
        lanesGapPx = lanesGapDp * resources.displayMetrics.density
        maxBars = max(1, (viewW / (barWidth + barGap)).toInt())
        rebuildSpikes()
        invalidate()
    }
}