package com.revapps.stereorecorder

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

object AudioTrimmer {

    fun trimAudio(
        inputFile: String,
        outputFile: String,
        startTimeMs: Long,
        endTimeMs: Long
    ): Boolean {
        if (inputFile.endsWith(".wav", ignoreCase = true)) {
            return trimWav(inputFile, outputFile, startTimeMs, endTimeMs)
        }

        var extractor: MediaExtractor? = null
        var muxer: MediaMuxer? = null
        try {
            extractor = MediaExtractor()
            extractor.setDataSource(inputFile)

            val trackCount = extractor.trackCount
            var audioTrackIndex = -1
            var format: MediaFormat? = null

            for (i in 0 until trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME)
                if (mime != null && mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = f
                    break
                }
            }

            if (audioTrackIndex < 0 || format == null) {
                Log.e("AudioTrimmer", "No audio track found in $inputFile")
                return false
            }

            val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
            Log.d("AudioTrimmer", "Audio MIME type: $mime")

            extractor.selectTrack(audioTrackIndex)

            val startUs = startTimeMs * 1000
            val endUs = endTimeMs * 1000
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)

            // For MP3, use a simpler approach - write raw audio data
            if (mime == "audio/mpeg") {
                return trimMp3Simple(extractor, outputFile, startUs, endUs, format)
            }

            // For other formats (AAC, etc), use MediaMuxer
            muxer = MediaMuxer(outputFile, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrackIndex = muxer.addTrack(format)
            muxer.start()

            val maxInputSize = format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1024 * 1024)
            val buffer = ByteBuffer.allocate(maxInputSize)
            val bufferInfo = MediaCodec.BufferInfo()

            while (true) {
                bufferInfo.size = extractor.readSampleData(buffer, 0)
                if (bufferInfo.size < 0) break

                val presentationTimeUs = extractor.sampleTime
                if (presentationTimeUs > endUs) break

                bufferInfo.offset = 0
                bufferInfo.flags = extractor.sampleFlags
                bufferInfo.presentationTimeUs = presentationTimeUs - startUs

                muxer.writeSampleData(outTrackIndex, buffer, bufferInfo)
                extractor.advance()
            }

            return true
        } catch (e: Exception) {
            Log.e("AudioTrimmer", "Error trimming audio", e)
            File(outputFile).delete()
            return false
        } finally {
            try { extractor?.release() } catch (_: Exception) {}
            try { 
                muxer?.stop()
                muxer?.release() 
            } catch (_: Exception) {}
        }
    }

    private fun trimWav(
        inputFile: String,
        outputFile: String,
        startTimeMs: Long,
        endTimeMs: Long
    ): Boolean {
        var rafIn: java.io.RandomAccessFile? = null
        var fosOut: FileOutputStream? = null
        try {
            val inFile = File(inputFile)
            if (!inFile.exists() || inFile.length() < 44) return false

            rafIn = java.io.RandomAccessFile(inFile, "r")
            val header = ByteArray(44)
            rafIn.readFully(header)

            // Read channels (offset 22), sampleRate (offset 24), bitsPerSample (offset 34)
            val channels = (header[22].toInt() and 0xFF) or ((header[23].toInt() and 0xFF) shl 8)
            val sampleRate = (header[24].toInt() and 0xFF) or
                    ((header[25].toInt() and 0xFF) shl 8) or
                    ((header[26].toInt() and 0xFF) shl 16) or
                    ((header[27].toInt() and 0xFF) shl 24)
            val bitsPerSample = (header[34].toInt() and 0xFF) or ((header[35].toInt() and 0xFF) shl 8)

            val bytesPerSample = (bitsPerSample / 8).coerceAtLeast(1)
            val blockAlign = channels * bytesPerSample
            val byteRate = sampleRate * blockAlign

            val totalDataLen = (inFile.length() - 44).coerceAtLeast(0)
            val startByte = ((startTimeMs * byteRate / 1000) / blockAlign * blockAlign).coerceIn(0, totalDataLen)
            val endByte = ((endTimeMs * byteRate / 1000) / blockAlign * blockAlign).coerceIn(startByte, totalDataLen)
            val cutLength = endByte - startByte

            fosOut = FileOutputStream(outputFile)
            // Write 44-byte WAV header for cutLength
            val outHeader = createWavHeader(cutLength, sampleRate, channels, bitsPerSample)
            fosOut.write(outHeader)

            rafIn.seek(44 + startByte)
            val buffer = ByteArray(8192)
            var remaining = cutLength
            while (remaining > 0) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = rafIn.read(buffer, 0, toRead)
                if (read <= 0) break
                fosOut.write(buffer, 0, read)
                remaining -= read
            }
            fosOut.flush()
            return true
        } catch (e: Exception) {
            Log.e("AudioTrimmer", "Error in WAV trim", e)
            File(outputFile).delete()
            return false
        } finally {
            try { rafIn?.close() } catch (_: Exception) {}
            try { fosOut?.close() } catch (_: Exception) {}
        }
    }

    private fun createWavHeader(
        audioDataLen: Long,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ): ByteArray {
        val totalDataLen = audioDataLen + 36
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()

        val header = ByteArray(44)
        header[0] = 'R'.code.toByte()
        header[1] = 'I'.code.toByte()
        header[2] = 'F'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte()
        header[9] = 'A'.code.toByte()
        header[10] = 'V'.code.toByte()
        header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte()
        header[13] = 'm'.code.toByte()
        header[14] = 't'.code.toByte()
        header[15] = ' '.code.toByte()
        header[16] = 16 // 4 bytes: size of 'fmt ' chunk
        header[17] = 0
        header[18] = 0
        header[19] = 0
        header[20] = 1 // format = 1 (PCM)
        header[21] = 0
        header[22] = channels.toByte()
        header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = (blockAlign.toInt() and 0xff).toByte()
        header[33] = ((blockAlign.toInt() shr 8) and 0xff).toByte()
        header[34] = bitsPerSample.toByte()
        header[35] = 0
        header[36] = 'd'.code.toByte()
        header[37] = 'a'.code.toByte()
        header[38] = 't'.code.toByte()
        header[39] = 'a'.code.toByte()
        header[40] = (audioDataLen and 0xff).toByte()
        header[41] = ((audioDataLen shr 8) and 0xff).toByte()
        header[42] = ((audioDataLen shr 16) and 0xff).toByte()
        header[43] = ((audioDataLen shr 24) and 0xff).toByte()
        return header
    }

    private fun trimMp3Simple(
        extractor: MediaExtractor,
        outputFile: String,
        startUs: Long,
        endUs: Long,
        format: MediaFormat
    ): Boolean {
        var outputStream: FileOutputStream? = null
        try {
            outputStream = FileOutputStream(outputFile)

            val buffer = ByteArray(8192)
            val bufferInfo = MediaCodec.BufferInfo()

            // Copy raw MP3 frames
            while (true) {
                val sampleSize = extractor.readSampleData(ByteBuffer.wrap(buffer), 0)
                if (sampleSize < 0) break

                val presentationTimeUs = extractor.sampleTime
                if (presentationTimeUs > endUs) break

                if (presentationTimeUs >= startUs) {
                    outputStream.write(buffer, 0, sampleSize)
                }

                extractor.advance()
            }

            outputStream.flush()
            outputStream.close()
            return true
        } catch (e: Exception) {
            Log.e("AudioTrimmer", "Error in MP3 trim", e)
            try { outputStream?.close() } catch (_: Exception) {}
            File(outputFile).delete()
            return false
        }
    }
}