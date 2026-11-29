package com.revapps.stereorecorder

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.*
import android.os.*
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import kotlin.math.abs
import kotlin.math.max
import android.media.AudioRecord as SysAudioRecord
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import com.revapps.stereorecorder.R

class RecordingService : Service() {

    companion object {
        const val CHANNEL_ID = "recording_service_channel"
        const val NOTIFICATION_ID = 1

        const val ACTION_START_RECORDING = "com.revapps.stereorecorder.START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.revapps.stereorecorder.STOP_RECORDING"
        const val ACTION_SAVE_RECORDING_LOCKSCREEN = "com.revapps.stereorecorder.SAVE_RECORDING_LOCKSCREEN"
        const val ACTION_PAUSE_RECORDING = "com.revapps.stereorecorder.PAUSE_RECORDING"
        const val ACTION_RESUME_RECORDING = "com.revapps.stereorecorder.RESUME_RECORDING"

        const val EXTRA_DIR_PATH = "DIR_PATH"
        const val EXTRA_FILENAME = "FILENAME"
        const val EXTRA_BIT_RATE = "BIT_RATE"
        const val EXTRA_SAMPLE_RATE = "SAMPLE_RATE"
        const val EXTRA_CHANNEL_COUNT = "CHANNEL_COUNT"
        const val EXTRA_FORMAT = "AUDIO_FORMAT"
        const val EXTRA_GAIN_DB = "GAIN_DB"

        const val ACTION_SERVICE_STOPPED = "com.revapps.stereorecorder.SERVICE_STOPPED"
        const val ACTION_STEREO_AMPLITUDE = "com.revapps.stereorecorder.STEREO_AMPLITUDE"

        @Volatile
        var onAmplitudeListener: ((Int, Int) -> Unit)? = null
    }

    private lateinit var wakeLock: PowerManager.WakeLock
    private val serviceScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.Job())

    // MediaRecorder for M4A and 3GP encoding
    private var mediaRecorder: MediaRecorder? = null

    // AudioRecord for amplitude monitoring
    private var audioRecord: SysAudioRecord? = null
    private var amplitudeThread: Thread? = null

    // WAV recording state
    private var wavAudioRecord: SysAudioRecord? = null
    private var wavRecordingThread: Thread? = null
    private var wavFileOutputStream: FileOutputStream? = null
    private var wavTotalDataBytes: Long = 0L
    private var isWavFormat = false
    private var wavChannels = 2

    @Volatile private var isRecording = false
    @Volatile private var isPaused = false

    private var currentDirPath: String = ""
    private var currentFilename: String = ""
    private var currentSampleRate: Int = 44100
    private var recordingStartTime: Long = 0L

    override fun onCreate() {
        super.onCreate()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StereoRecorder::RecordingWakelock")
        createNotificationChannel()
        Log.d("RecordingService", "Service created")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START_RECORDING -> startRecording(intent)
            ACTION_STOP_RECORDING -> {
                stopRecording()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_SAVE_RECORDING_LOCKSCREEN -> {
                saveRecordingNow()
                stopRecording()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PAUSE_RECORDING -> pauseRecording()
            ACTION_RESUME_RECORDING -> resumeRecording()
            else -> startRecording(intent)
        }
        return START_STICKY
    }

    private fun startRecording(intent: Intent?) {
        if (isRecording) return

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED) {
            Log.e("RecordingService", "RECORD_AUDIO not granted")
            stopSelf()
            return
        }

        val dirPath     = intent?.getStringExtra(EXTRA_DIR_PATH).orEmpty()
        val filenameRaw = intent?.getStringExtra(EXTRA_FILENAME).orEmpty()
        val sampleRate  = intent?.getIntExtra(EXTRA_SAMPLE_RATE, 44100) ?: 44100
        val bitRate     = intent?.getIntExtra(EXTRA_BIT_RATE, 128_000) ?: 128_000
        val format      = intent?.getStringExtra(EXTRA_FORMAT)?.lowercase() ?: "m4a"
        val gainDb      = intent?.getIntExtra(EXTRA_GAIN_DB, 0) ?: 0

        isWavFormat = (format == "wav" || format == "mp3")

        val baseDir = if (dirPath.isNotBlank()) File(dirPath) else (externalCacheDir ?: cacheDir)
        if (!baseDir.exists()) baseDir.mkdirs()

        val filename = filenameRaw
            .replace(Regex("\\.(mp3|m4a|wav|3gp)$", RegexOption.IGNORE_CASE), "")
            .let { "$it.$format" }
        val outFile = File(baseDir, filename)

        currentDirPath   = dirPath
        currentFilename  = filename
        currentSampleRate = sampleRate
        recordingStartTime = SystemClock.elapsedRealtime()

        startForeground(NOTIFICATION_ID, createNotification())
        if (!wakeLock.isHeld) wakeLock.acquire()

        try {
            if (isWavFormat) {
                startWavRecording(outFile, sampleRate, gainDb)
            } else {
                val outputFormat = if (format == "3gp") {
                    MediaRecorder.OutputFormat.THREE_GPP
                } else {
                    MediaRecorder.OutputFormat.MPEG_4
                }

                @Suppress("DEPRECATION")
                mediaRecorder = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                    MediaRecorder(this) else MediaRecorder()).apply {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                    setOutputFormat(outputFormat)
                    setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                    setAudioChannels(2)                    // stereo
                    setAudioSamplingRate(sampleRate)
                    setAudioEncodingBitRate(bitRate)
                    setOutputFile(outFile.absolutePath)
                    prepare()
                    start()
                }

                isPaused   = false
                isRecording = true

                // Separate thread just for amplitude broadcasting
                startAmplitudeMonitor()
            }

            Log.d("RecordingService", "Recording started [$format, +$gainDb dB] -> ${outFile.absolutePath}")

        } catch (e: Exception) {
            Log.e("RecordingService", "Failed to start recording", e)
            stopForeground(true)
            if (wakeLock.isHeld) wakeLock.release()
            stopSelf()
        }
    }

    // ── WAV Recording with Direct PCM dB Gain Boost ───────────────────────────
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun startWavRecording(outFile: File, sampleRate: Int, gainDb: Int) {
        var channelMask = AudioFormat.CHANNEL_IN_STEREO
        wavChannels = 2
        val encoding = AudioFormat.ENCODING_PCM_16BIT

        var minBuf = try {
            SysAudioRecord.getMinBufferSize(sampleRate, channelMask, encoding)
        } catch (_: Exception) { -1 }

        if (minBuf <= 0) {
            channelMask = AudioFormat.CHANNEL_IN_MONO
            wavChannels = 1
            minBuf = try {
                SysAudioRecord.getMinBufferSize(sampleRate, channelMask, encoding).takeIf { it > 0 } ?: 4096
            } catch (_: Exception) { 4096 }
        }

        val rec = try {
            SysAudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate, channelMask, encoding, minBuf * 2
            ).takeIf { it.state == SysAudioRecord.STATE_INITIALIZED }
        } catch (_: Exception) { null }

        if (rec == null) {
            throw RuntimeException("Could not initialize AudioRecord for WAV")
        }

        rec.startRecording()
        wavAudioRecord = rec
        wavTotalDataBytes = 0L

        // Write 44-byte placeholder header
        val fos = FileOutputStream(outFile)
        fos.write(ByteArray(44))
        wavFileOutputStream = fos

        isPaused = false
        isRecording = true

        wavRecordingThread = Thread {
            val buf = ShortArray(minBuf / 2)
            val byteBuf = ByteArray(buf.size * 2)
            val gainFactor = if (gainDb > 0) Math.pow(10.0, gainDb / 20.0).toFloat() else 1.0f
            var lastBroadcast = 0L

            while (isRecording) {
                if (isPaused) {
                    try { Thread.sleep(50) } catch (_: InterruptedException) { break }
                    continue
                }

                val read = try {
                    rec.read(buf, 0, buf.size)
                } catch (_: Exception) { -1 }

                if (read > 0) {
                    var peakL = 0
                    var peakR = 0
                    var byteIdx = 0

                    for (i in 0 until read) {
                        // Apply user-configured dB boost directly into PCM samples
                        val rawSample = buf[i].toFloat()
                        val amplified = (rawSample * gainFactor).toInt().coerceIn(-32768, 32767)
                        val shortVal = amplified.toShort()

                        val absVal = abs(shortVal.toInt())
                        if (wavChannels == 2) {
                            if (i % 2 == 0) {
                                if (absVal > peakL) peakL = absVal
                            } else {
                                if (absVal > peakR) peakR = absVal
                            }
                        } else {
                            if (absVal > peakL) peakL = absVal
                            peakR = peakL
                        }

                        // Little endian 16-bit PCM bytes
                        byteBuf[byteIdx++] = (shortVal.toInt() and 0xFF).toByte()
                        byteBuf[byteIdx++] = ((shortVal.toInt() shr 8) and 0xFF).toByte()
                    }

                    try {
                        wavFileOutputStream?.write(byteBuf, 0, byteIdx)
                        wavTotalDataBytes += byteIdx
                    } catch (e: Exception) {
                        Log.e("RecordingService", "Error writing WAV bytes", e)
                    }

                    val now = SystemClock.elapsedRealtime()
                    if (now - lastBroadcast >= 40) {
                        try {
                            onAmplitudeListener?.invoke(peakL, peakR)
                        } catch (_: Exception) {}

                        try {
                            val intent = Intent(ACTION_STEREO_AMPLITUDE).apply {
                                setPackage(packageName)
                                putExtra("ampL", peakL)
                                putExtra("ampR", peakR)
                            }
                            sendBroadcast(intent)
                        } catch (_: Exception) {}
                        lastBroadcast = now
                    }
                }
            }

            try { rec.stop() } catch (_: Exception) {}
            try { rec.release() } catch (_: Exception) {}
            wavAudioRecord = null

            try {
                wavFileOutputStream?.flush()
                wavFileOutputStream?.close()
            } catch (_: Exception) {}
            wavFileOutputStream = null

            // Write final RIFF header with accurate data size
            writeWavHeader(outFile, wavChannels, currentSampleRate, 16, wavTotalDataBytes)
        }.apply {
            name = "WavRecordingThread"
            start()
        }
    }

    private fun writeWavHeader(
        file: File,
        channels: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        dataLength: Long
    ) {
        var raf: RandomAccessFile? = null
        try {
            if (!file.exists()) return
            raf = RandomAccessFile(file, "rw")
            raf.seek(0)
            val totalDataLen = dataLength + 36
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
            header[16] = 16
            header[17] = 0
            header[18] = 0
            header[19] = 0
            header[20] = 1 // PCM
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
            header[40] = (dataLength and 0xff).toByte()
            header[41] = ((dataLength shr 8) and 0xff).toByte()
            header[42] = ((dataLength shr 16) and 0xff).toByte()
            header[43] = ((dataLength shr 24) and 0xff).toByte()
            raf.write(header)
        } catch (e: Exception) {
            Log.e("RecordingService", "Failed to write WAV header", e)
        } finally {
            try { raf?.close() } catch (_: Exception) {}
        }
    }

    // ── Amplitude monitoring (for M4A / 3GP) ───────────────────────────────────
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun startAmplitudeMonitor() {
        val sampleRate = currentSampleRate
        val channelMask = AudioFormat.CHANNEL_IN_STEREO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = try {
            SysAudioRecord.getMinBufferSize(sampleRate, channelMask, encoding)
                .takeIf { it > 0 } ?: 4096
        } catch (_: Exception) { 4096 }

        var rec: SysAudioRecord? = try {
            SysAudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate, channelMask, encoding, minBuf * 2
            ).takeIf { it.state == SysAudioRecord.STATE_INITIALIZED }
        } catch (_: Exception) { null }

        if (rec != null) {
            try {
                rec.startRecording()
                if (rec.recordingState != SysAudioRecord.RECORDSTATE_RECORDING) {
                    rec.release()
                    rec = null
                }
            } catch (_: Exception) {
                try { rec?.release() } catch (_: Exception) {}
                rec = null
            }
        }

        amplitudeThread = Thread {
            val buf = ShortArray(minBuf / 2)
            var lastBroadcast = 0L

            while (isRecording) {
                if (isPaused) {
                    try { Thread.sleep(50) } catch (_: InterruptedException) { break }
                    continue
                }

                var peakL = 0
                var peakR = 0

                // 1. Capture true stereo channels on phones supporting stereo mic recording (non-blocking)
                val activeRec = rec
                if (activeRec != null) {
                    val read = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        try {
                            activeRec.read(buf, 0, buf.size, SysAudioRecord.READ_NON_BLOCKING)
                        } catch (_: Exception) { -1 }
                    } else {
                        try {
                            activeRec.read(buf, 0, buf.size)
                        } catch (_: Exception) { -1 }
                    }

                    if (read > 0) {
                        var i = 0
                        while (i + 1 < read) {
                            val l = abs(buf[i].toInt())
                            if (l > peakL) peakL = l
                            val r = abs(buf[i + 1].toInt())
                            if (r > peakR) peakR = r
                            i += 2
                        }
                    }
                }

                // 2. Seamless fallback to MediaRecorder.maxAmplitude if concurrent capture is unsupported (e.g. Infinix)
                if (peakL == 0 && peakR == 0) {
                    val maxAmp = try {
                        if (isRecording && !isPaused) {
                            mediaRecorder?.maxAmplitude ?: 0
                        } else {
                            0
                        }
                    } catch (_: Exception) { 0 }
                    peakL = maxAmp
                    peakR = maxAmp
                }

                val now = SystemClock.elapsedRealtime()
                if (now - lastBroadcast >= 40) {
                    // Direct in-memory callback (instant, zero latency)
                    try {
                        onAmplitudeListener?.invoke(peakL, peakR)
                    } catch (_: Exception) {}

                    // Package-explicit broadcast for receiver
                    try {
                        val intent = Intent(ACTION_STEREO_AMPLITUDE).apply {
                            setPackage(packageName)
                            putExtra("ampL", peakL)
                            putExtra("ampR", peakR)
                        }
                        sendBroadcast(intent)
                    } catch (_: Exception) {}

                    lastBroadcast = now
                }

                try { Thread.sleep(35) } catch (_: InterruptedException) { break }
            }

            try { rec?.stop() } catch (_: Exception) {}
            try { rec?.release() } catch (_: Exception) {}
            rec = null
        }.apply {
            name = "AmplitudeMonitorThread"
            start()
        }
    }

    // ── Pause / Resume ────────────────────────────────────────────────────────

    private fun pauseRecording() {
        if (!isRecording || isPaused) return
        if (isWavFormat) {
            isPaused = true
            Log.d("RecordingService", "WAV recording paused")
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                mediaRecorder?.pause()
                isPaused = true
                Log.d("RecordingService", "MediaRecorder paused")
            } catch (e: Exception) {
                Log.e("RecordingService", "Pause failed", e)
            }
        }
    }

    private fun resumeRecording() {
        if (!isRecording || !isPaused) return
        if (isWavFormat) {
            isPaused = false
            Log.d("RecordingService", "WAV recording resumed")
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                mediaRecorder?.resume()
                isPaused = false
                Log.d("RecordingService", "MediaRecorder resumed")
            } catch (e: Exception) {
                Log.e("RecordingService", "Resume failed", e)
            }
        }
    }

    // ── Stop ──────────────────────────────────────────────────────────────────

    private fun stopRecording() {
        if (!isRecording && mediaRecorder == null && wavAudioRecord == null) return
        isPaused   = false
        isRecording = false

        if (isWavFormat) {
            try { wavRecordingThread?.join(1000) } catch (_: Exception) {}
            wavRecordingThread = null
        } else {
            try { amplitudeThread?.join(1000) } catch (_: Exception) {}
            amplitudeThread = null

            try {
                mediaRecorder?.stop()
                mediaRecorder?.release()
            } catch (e: Exception) {
                Log.e("RecordingService", "Error stopping MediaRecorder", e)
            }
            mediaRecorder = null
        }

        if (wakeLock.isHeld) wakeLock.release()
        sendBroadcast(Intent(ACTION_SERVICE_STOPPED).setPackage(packageName))
        stopForeground(true)
    }

    // ── Save (lock-screen action) ─────────────────────────────────────────────

    private fun saveRecordingNow() {
        try {
            val elapsedSeconds = (SystemClock.elapsedRealtime() - recordingStartTime) / 1000L
            val minutes  = elapsedSeconds / 60
            val seconds  = elapsedSeconds % 60
            val formattedDuration = String.format("%02d:%02d.00", minutes, seconds)

            val musicDirPath = "${Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)}/Stereo_RecorderPro/"
            val audioRecordingsDir = File(musicDirPath)
            if (!audioRecordingsDir.exists()) audioRecordingsDir.mkdirs()

            val oldFile = File("$currentDirPath/$currentFilename")
            val ext = if (oldFile.extension.isNotBlank()) oldFile.extension else "m4a"
            val newFilenameWithoutExt = currentFilename.substringBeforeLast(".")
            val newFile = File(musicDirPath, "$newFilenameWithoutExt.$ext")

            if (oldFile.exists() && oldFile.renameTo(newFile)) {
                android.media.MediaScannerConnection.scanFile(
                    this, arrayOf(newFile.absolutePath), null, null)

                val record = AudioRecord(
                    filename  = newFilenameWithoutExt,
                    filePath  = newFile.absolutePath,
                    timestamp = java.util.Date().time,
                    duration  = formattedDuration,
                    ampsPath  = "$musicDirPath$newFilenameWithoutExt"
                )

                val db = AppDatabase.getInstance(this)
                serviceScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    try {
                        db.audioRecordDao().insert(record)
                        Log.d("RecordingService", "Inserted lockscreen record into DB")
                    } catch (e: Exception) {
                        Log.e("RecordingService", "Failed to insert record", e)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("RecordingService", "Error saving lockscreen record", e)
        }
    }

    // ── Notification ──────────────────────────────────────────────────────────

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Recording Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows when audio recording is active in background"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun createNotification(): Notification {
        val openAppPI = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val savePI = PendingIntent.getService(
            this, 1,
            Intent(this, RecordingService::class.java).apply { action = ACTION_SAVE_RECORDING_LOCKSCREEN },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pausePI = PendingIntent.getService(
            this, 2,
            Intent(this, RecordingService::class.java).apply { action = ACTION_PAUSE_RECORDING },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val resumePI = PendingIntent.getService(
            this, 3,
            Intent(this, RecordingService::class.java).apply { action = ACTION_RESUME_RECORDING },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Recording Audio (Stereo)")
            .setContentText("Recording continues with screen off")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(openAppPI)
            .addAction(R.drawable.ic_baseline_play_arrow_24, "Resume", resumePI)
            .addAction(R.drawable.ic_pause, "Pause", pausePI)
            .addAction(R.drawable.ic_close, "Save", savePI)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(true)
            .setUsesChronometer(true)
            .build()
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onDestroy() {
        super.onDestroy()
        Log.d("RecordingService", "Service destroying")
        serviceScope.cancel()
        stopRecording()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.d("RecordingService", "Task removed; service continues (START_STICKY)")
    }
}
