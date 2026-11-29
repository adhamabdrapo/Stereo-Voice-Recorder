package com.revapps.stereorecorder

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.math.abs

class WaveformRendererView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.strokeColor)
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
    }

    private var amplitudes = mutableListOf<Float>()
    private var isLoading = false

    fun loadAudio(filePath: String) {
        isLoading = true
        invalidate()
        
        GlobalScope.launch(Dispatchers.IO) {
            val amps = extractAmplitudes(filePath)
            withContext(Dispatchers.Main) {
                amplitudes.clear()
                amplitudes.addAll(amps)
                isLoading = false
                invalidate()
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        
        if (isLoading) {
            // Can draw a loading text or leave blank
            return
        }
        
        if (amplitudes.isEmpty()) return

        val width = width.toFloat()
        val height = height.toFloat()
        val centerY = height / 2f
        
        val barWidth = 8f
        val space = 4f
        val barCount = (width / (barWidth + space)).toInt()

        if (barCount <= 0) return

        // Downsample or upsample amplitudes to fit barCount
        val displayAmplitudes = FloatArray(barCount)
        val ratio = amplitudes.size.toFloat() / barCount
        for (i in 0 until barCount) {
            val startIdx = (i * ratio).toInt()
            var endIdx = ((i + 1) * ratio).toInt()
            if (endIdx > amplitudes.size) endIdx = amplitudes.size
            if (startIdx >= endIdx) {
                displayAmplitudes[i] = if (startIdx < amplitudes.size) amplitudes[startIdx] else 0f
            } else {
                var max = 0f
                for (j in startIdx until endIdx) {
                    if (amplitudes[j] > max) max = amplitudes[j]
                }
                displayAmplitudes[i] = max
            }
        }

        // Find global max to normalize
        val maxAmp = displayAmplitudes.maxOrNull() ?: 1f
        val normalization = if (maxAmp > 0) (height / 2f) / maxAmp else 1f

        var x = 0f
        for (amp in displayAmplitudes) {
            val scaledAmp = amp * normalization * 0.8f // 80% max height
            canvas.drawLine(x, centerY - scaledAmp, x, centerY + scaledAmp, paint)
            x += barWidth + space
        }
    }

    private fun extractAmplitudes(filePath: String): List<Float> {
        val result = mutableListOf<Float>()
        var extractor: MediaExtractor? = null
        var decoder: MediaCodec? = null

        try {
            extractor = MediaExtractor()
            extractor.setDataSource(filePath)

            var audioTrackIndex = -1
            var format: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }

            if (audioTrackIndex < 0 || format == null) return emptyList()

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return emptyList()
            decoder = MediaCodec.createDecoderByType(mime)
            decoder.configure(format, null, null, 0)
            decoder.start()

            val info = MediaCodec.BufferInfo()
            val TIMEOUT_US = 10000L
            var isEOS = false

            // We only need a rough sample, so we can skip through the file
            // Decoding entire file is slow, so we decode snippets throughout the file
            val durationUs = format.getLong(MediaFormat.KEY_DURATION)
            val stepUs = durationUs / 200L // Take 200 samples

            for (i in 0..200) {
                val targetUs = i * stepUs
                extractor.seekTo(targetUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                
                var inIndex = decoder.dequeueInputBuffer(TIMEOUT_US)
                if (inIndex >= 0) {
                    val buffer = decoder.getInputBuffer(inIndex)!!
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) {
                        decoder.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    } else {
                        decoder.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }

                var outIndex = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
                var maxVal = 0f
                if (outIndex >= 0) {
                    val outBuffer = decoder.getOutputBuffer(outIndex)!!
                    outBuffer.position(info.offset)
                    val shortBuf = outBuffer.asShortBuffer()
                    while (shortBuf.hasRemaining()) {
                        val v = abs(shortBuf.get().toInt()).toFloat()
                        if (v > maxVal) maxVal = v
                    }
                    decoder.releaseOutputBuffer(outIndex, false)
                    result.add(maxVal)
                } else {
                    result.add(0f)
                }
            }

        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            try { decoder?.stop() } catch (_: Exception) {}
            try { decoder?.release() } catch (_: Exception) {}
            try { extractor?.release() } catch (_: Exception) {}
        }
        return result
    }
}
