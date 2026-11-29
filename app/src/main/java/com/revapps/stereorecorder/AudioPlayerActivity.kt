package com.revapps.stereorecorder

import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.LayoutInflater
import android.widget.ImageButton
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.res.ResourcesCompat
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.text.DecimalFormat
import java.text.NumberFormat

class AudioPlayerActivity : AppCompatActivity() {
    private lateinit var mediaPlayer: MediaPlayer

    private var equalizer: Equalizer? = null
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var eqDialog: BottomSheetDialog? = null

    private lateinit var toolbar: MaterialToolbar
    private lateinit var tvFilename: TextView

    private lateinit var tvTrackProgress: TextView
    private lateinit var tvTrackDuration: TextView

    private lateinit var btnPlay: ImageButton
    private lateinit var btnBackward: ImageButton
    private lateinit var btnForward: ImageButton
    private lateinit var speedChip: Chip
    private lateinit var chipEqualizer: Chip
    private lateinit var seekBar: SeekBar

    private lateinit var runnable: Runnable
    private lateinit var handler: Handler
    private val delay = 500L // reduced to 500 milliseconds
    private val jumpValue = 5000 //Increased to 5 seconds

    private var playbackSpeed = 1.0f

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_audio_player)

        val filePath = intent.getStringExtra("filepath")
        val fileName = intent.getStringExtra("filename")

        toolbar = findViewById(R.id.toolbar)
        tvFilename = findViewById(R.id.tvFilename)
        tvTrackDuration = findViewById(R.id.tvTrackDuration)
        tvTrackProgress = findViewById(R.id.tvTrackProgress)
        speedChip = findViewById(R.id.chip)
        chipEqualizer = findViewById(R.id.chipEqualizer)

        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)
        toolbar.setNavigationOnClickListener {
            onBackPressed()
        }

        tvFilename.text = fileName

        mediaPlayer = MediaPlayer()
        mediaPlayer.apply {
            setDataSource(filePath)
            prepare()
        }

        setupAudioEffects()

        tvTrackDuration.text = dateFormat(mediaPlayer.duration)

        btnBackward = findViewById(R.id.btnBackward)
        btnForward = findViewById(R.id.btnForward)
        btnPlay = findViewById(R.id.btnPlay)
        seekBar = findViewById(R.id.seekBar)

        handler = Handler(Looper.getMainLooper())
        runnable = Runnable {
            seekBar.progress = mediaPlayer.currentPosition
            tvTrackProgress.text = dateFormat(mediaPlayer.currentPosition)
            handler.postDelayed(runnable, delay)
        }

        btnPlay.setOnClickListener {
            playPausePlayer()
        }

        //Add the progress
        seekBar.max = mediaPlayer.duration

        mediaPlayer.setOnCompletionListener {
            btnPlay.setImageResource(R.drawable.ic_play_circle)
            handler.removeCallbacks(runnable)
        }

        btnForward.setOnClickListener {
            mediaPlayer.seekTo(mediaPlayer.currentPosition + jumpValue)
        }

        btnBackward.setOnClickListener {
            mediaPlayer.seekTo(mediaPlayer.currentPosition - jumpValue)
        }

        speedChip.setOnClickListener {
            playbackSpeed = when (playbackSpeed) {
                2f -> 0.5f
                else -> playbackSpeed + 0.5f
            }

            mediaPlayer.playbackParams = PlaybackParams().setSpeed(playbackSpeed)
            speedChip.text = "x $playbackSpeed"
        }

        chipEqualizer.setOnClickListener {
            if (eqDialog?.isShowing == true) return@setOnClickListener
            showEqualizerDialog()
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    mediaPlayer.seekTo(progress)
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }

    private fun setupAudioEffects() {
        val prefs = getSharedPreferences("AudioEffectsPrefs", MODE_PRIVATE)
        val isEnabled = prefs.getBoolean("eq_enabled", true)
        val boostDb = prefs.getInt("boost_db", 0)

        try {
            equalizer = Equalizer(0, mediaPlayer.audioSessionId).apply {
                enabled = isEnabled
                val numBands = numberOfBands.toInt()
                for (i in 0 until numBands) {
                    val savedMilliBels = prefs.getInt("band_$i", 0)
                    setBandLevel(i.toShort(), savedMilliBels.toShort())
                }
            }
        } catch (e: Exception) {
            Log.e("AudioPlayerActivity", "Equalizer init error", e)
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                loudnessEnhancer = LoudnessEnhancer(mediaPlayer.audioSessionId).apply {
                    setTargetGain(boostDb * 100) // 1 dB = 100 mB
                    enabled = isEnabled && boostDb > 0
                }
            }
        } catch (e: Exception) {
            Log.e("AudioPlayerActivity", "LoudnessEnhancer init error", e)
        }
    }

    private fun showEqualizerDialog() {
        val dialog = BottomSheetDialog(this)
        eqDialog = dialog
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_equalizer, null)
        dialog.setContentView(view)

        val prefs = getSharedPreferences("AudioEffectsPrefs", MODE_PRIVATE)
        val switchEqEnabled = view.findViewById<Switch>(R.id.switchEqEnabled)
        val seekBarBoost = view.findViewById<SeekBar>(R.id.seekBarBoost)
        val tvBoostValue = view.findViewById<TextView>(R.id.tvBoostValue)
        val chipGroupPresets = view.findViewById<ChipGroup>(R.id.chipGroupPresets)
        val btnCloseEq = view.findViewById<MaterialButton>(R.id.btnCloseEq)

        val bandSeekBars = listOf(
            view.findViewById<SeekBar>(R.id.seekBarBand0),
            view.findViewById<SeekBar>(R.id.seekBarBand1),
            view.findViewById<SeekBar>(R.id.seekBarBand2),
            view.findViewById<SeekBar>(R.id.seekBarBand3),
            view.findViewById<SeekBar>(R.id.seekBarBand4)
        )
        val bandValTexts = listOf(
            view.findViewById<TextView>(R.id.tvBand0Val),
            view.findViewById<TextView>(R.id.tvBand1Val),
            view.findViewById<TextView>(R.id.tvBand2Val),
            view.findViewById<TextView>(R.id.tvBand3Val),
            view.findViewById<TextView>(R.id.tvBand4Val)
        )

        // 1. Initial State
        val isEnabled = prefs.getBoolean("eq_enabled", true)
        val currentBoost = prefs.getInt("boost_db", 0)
        switchEqEnabled.isChecked = isEnabled
        seekBarBoost.progress = currentBoost
        tvBoostValue.text = "+$currentBoost dB"

        val numBands = equalizer?.numberOfBands?.toInt() ?: 5
        for (i in 0 until minOf(5, numBands)) {
            val savedMilliBels = prefs.getInt("band_$i", 0) // -1000 to +1000
            val db = savedMilliBels / 100
            val progress = db + 10 // maps -10..+10 to 0..20
            bandSeekBars[i].progress = progress
            bandValTexts[i].text = if (db > 0) "+$db dB" else "$db dB"
        }

        // 2. Enable/Disable Toggle
        switchEqEnabled.setOnCheckedChangeListener { _, checked ->
            prefs.edit().putBoolean("eq_enabled", checked).apply()
            equalizer?.enabled = checked
            loudnessEnhancer?.enabled = checked && (seekBarBoost.progress > 0)
        }

        // 3. Volume Boost Slider (Loudness Enhancer dB)
        seekBarBoost.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                tvBoostValue.text = "+$progress dB"
                if (fromUser) {
                    prefs.edit().putInt("boost_db", progress).apply()
                    try {
                        loudnessEnhancer?.setTargetGain(progress * 100)
                        loudnessEnhancer?.enabled = switchEqEnabled.isChecked && progress > 0
                    } catch (e: Exception) {
                        Log.e("AudioPlayerActivity", "Error setting gain", e)
                    }
                }
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        // 4. Band Sliders
        for (i in 0 until minOf(5, numBands)) {
            bandSeekBars[i].setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val db = progress - 10 // -10 to +10 dB
                    val milliBels = db * 100
                    bandValTexts[i].text = if (db > 0) "+$db dB" else "$db dB"

                    if (fromUser) {
                        chipGroupPresets.clearCheck()
                        prefs.edit().putInt("band_$i", milliBels).apply()
                        try {
                            equalizer?.setBandLevel(i.toShort(), milliBels.toShort())
                        } catch (e: Exception) {
                            Log.e("AudioPlayerActivity", "Error setting band $i", e)
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }

        // Helper to apply preset bands
        fun applyPreset(presetDbs: List<Int>) {
            val editor = prefs.edit()
            for (i in 0 until minOf(5, numBands, presetDbs.size)) {
                val db = presetDbs[i]
                val milliBels = db * 100
                val progress = db + 10
                bandSeekBars[i].progress = progress
                bandValTexts[i].text = if (db > 0) "+$db dB" else "$db dB"
                editor.putInt("band_$i", milliBels)
                try {
                    equalizer?.setBandLevel(i.toShort(), milliBels.toShort())
                } catch (e: Exception) {}
            }
            editor.apply()
        }

        // 5. Presets
        view.findViewById<Chip>(R.id.chipVoice).setOnClickListener {
            // Voice Boost: Cuts low rumble, enhances voice clarity (910Hz & 3.6kHz)
            applyPreset(listOf(-4, -2, 5, 6, 2))
        }
        view.findViewById<Chip>(R.id.chipBass).setOnClickListener {
            applyPreset(listOf(7, 5, 0, 0, -1))
        }
        view.findViewById<Chip>(R.id.chipTreble).setOnClickListener {
            applyPreset(listOf(-2, 0, 2, 6, 7))
        }
        view.findViewById<Chip>(R.id.chipFlat).setOnClickListener {
            applyPreset(listOf(0, 0, 0, 0, 0))
        }
        view.findViewById<Chip>(R.id.chipRock).setOnClickListener {
            applyPreset(listOf(5, 3, -1, 3, 5))
        }
        view.findViewById<Chip>(R.id.chipPop).setOnClickListener {
            applyPreset(listOf(-1, 2, 5, 3, -1))
        }

        btnCloseEq.setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            eqDialog = null
        }

        dialog.show()
    }

    private fun playPausePlayer() {
        if (!mediaPlayer.isPlaying) {
            mediaPlayer.start()
            btnPlay.setImageResource(R.drawable.ic_pause_circle)
            handler.postDelayed(runnable, delay)
        } else {
            mediaPlayer.pause()
            btnPlay.setImageResource(R.drawable.ic_play_circle)
            handler.removeCallbacks(runnable)
        }
    }

    override fun onBackPressed() {
        super.onBackPressed()
        cleanupPlayer()
    }

    override fun onDestroy() {
        super.onDestroy()
        cleanupPlayer()
    }

    private fun cleanupPlayer() {
        try { equalizer?.release() } catch (_: Exception) {}
        equalizer = null
        try { loudnessEnhancer?.release() } catch (_: Exception) {}
        loudnessEnhancer = null

        try {
            if (mediaPlayer.isPlaying) {
                mediaPlayer.stop()
            }
            mediaPlayer.release()
        } catch (_: Exception) {}
        handler.removeCallbacks(runnable)
    }

    private fun dateFormat(duration: Int): String {
        var d = duration / 1000
        var s = d % 60
        var m = (d / 60 % 60)
        var h = ((d - m * 60) / 360).toInt()

        val f: NumberFormat = DecimalFormat("00")
        var str = "$m:${f.format(s)}"

        if (h > 0)
            str = "$h:$str"
        return str
    }
}
