package com.revapps.stereorecorder

import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.core.content.res.ResourcesCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.room.Room
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.Boolean
import kotlin.Float

class GalleryActivity : AppCompatActivity(), OnItemClickListener {

    private lateinit var records: ArrayList<AudioRecord>
    private lateinit var mAdapter: Adapter
    private lateinit var db: AppDatabase

    private var allChecked = false
    private var isInEditMode = false

    private lateinit var toolbar: MaterialToolbar

    private lateinit var editBar: View
    private lateinit var btnClose: ImageButton
    private lateinit var btnSelectAll: ImageButton

    private lateinit var searchInput: TextInputEditText
    private lateinit var bottomSheet: LinearLayout
    private lateinit var bottomSheetBehavior: BottomSheetBehavior<LinearLayout>

    private lateinit var btnRename: ImageButton
    private lateinit var btnDelete: ImageButton
    private lateinit var tvRename: TextView
    private lateinit var tvDelete: TextView
    private lateinit var btnCut: ImageButton
    private lateinit var tvCut: TextView
    private lateinit var btnShare: ImageButton
    private lateinit var tvShare: TextView
    private lateinit var recyclerview: RecyclerView

    private val activityScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.Job())

    var background = R.drawable.background_round

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gallery)

        recyclerview = findViewById(R.id.recyclerview)

        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)
        toolbar.setNavigationOnClickListener {
            onBackPressed()
        }

        btnRename = findViewById(R.id.btnEdit)
        btnDelete = findViewById(R.id.btnDelete)
        tvRename = findViewById(R.id.tvEdit)
        tvDelete = findViewById(R.id.tvDelete)
        btnCut = findViewById(R.id.btnCut)
        tvCut = findViewById(R.id.tvCut)

        editBar = findViewById(R.id.editBar)
        btnClose = findViewById(R.id.btnClose)
        btnSelectAll = findViewById(R.id.btnSelectAll)

        bottomSheet = findViewById(R.id.bottomSheet)
        bottomSheetBehavior = BottomSheetBehavior.from(bottomSheet)
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN

        btnShare = findViewById(R.id.btnShare)
        tvShare = findViewById(R.id.tvShare)

        records = ArrayList()

        db = AppDatabase.getInstance(this)

        mAdapter = Adapter(records, this)

        recyclerview.apply {
            adapter = mAdapter
            layoutManager = LinearLayoutManager(context)
        }

        fetchAll()

        searchInput = findViewById(R.id.search_input)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(p0: CharSequence?, p1: Int, p2: Int, p3: Int) {}

            override fun onTextChanged(p0: CharSequence?, p1: Int, p2: Int, p3: Int) {
                val query = p0.toString()
                searchDatabase(query)
            }

            override fun afterTextChanged(p0: Editable?) {}
        })

        btnClose.setOnClickListener {
            leaveEditMode()
        }

        btnSelectAll.setOnClickListener {
            allChecked = !allChecked
            records.forEach { it.isChecked = allChecked }
            mAdapter.notifyDataSetChanged()
            updateButtonStates()
        }

        btnDelete.setOnClickListener {
            if (isInEditMode) {
                showDeleteConfirmationDialog()
            }
        }

        btnShare.setOnClickListener {
            if (isInEditMode) {
                shareSelectedAudio()
            }
        }

        btnRename.setOnClickListener {
            if (isInEditMode) {
                showRenameDialog()
            }
        }

        btnCut.setOnClickListener {
            if (isInEditMode) {
                val record = records.firstOrNull { it.isChecked }
                if (record != null) {
                    showCutAudioDialog(record)
                }
            }
        }
    }



    private fun shareSelectedAudio() {
        val selectedRecords = records.filter { it.isChecked }
        if (selectedRecords.isEmpty()) {
            Toast.makeText(this, "Please select a recording to share", Toast.LENGTH_SHORT).show()
            return
        }

        val uris = ArrayList<Uri>()
        selectedRecords.forEach { record ->
            val audioFile = File(record.filePath)
            if (audioFile.exists()) {
                uris.add(FileProvider.getUriForFile(this, "com.revapps.stereorecorder.fileprovider", audioFile))
            }
        }

        if (uris.isEmpty()) {
            Toast.makeText(this, "No valid files to share.", Toast.LENGTH_SHORT).show()
            return
        }

        val shareIntent = Intent().apply {
            val promoText = "🎙️ Download Stereo Recorder for high-quality audio recording!\n\nhttps://play.google.com/store/apps/details?id=com.revapps.stereorecorder"
            putExtra(Intent.EXTRA_TEXT, promoText)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

            if (uris.size == 1) {
                action = Intent.ACTION_SEND
                putExtra(Intent.EXTRA_STREAM, uris[0])
                type = "audio/*"
            } else {
                action = Intent.ACTION_SEND_MULTIPLE
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                type = "audio/*"
            }
        }

        startActivity(Intent.createChooser(shareIntent, "Share Recording via"))
    }


    private fun enterEditMode() {
        isInEditMode = true
        supportActionBar?.setDisplayHomeAsUpEnabled(false)
        supportActionBar?.setDisplayShowHomeEnabled(false)
        editBar.visibility = View.VISIBLE
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
        mAdapter.setEditMode(true)
        // This line was added:
        updateButtonStates()
    }

    private fun leaveEditMode() {
        isInEditMode = false
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.setDisplayShowHomeEnabled(true)
        editBar.visibility = View.GONE
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        records.forEach { it.isChecked = false }
        mAdapter.setEditMode(false)
        mAdapter.notifyDataSetChanged()
        updateButtonStates()
    }

    private fun updateButtonStates() {
        val selectedCount = records.count { it.isChecked }

        when {
            !isInEditMode -> disableAllButtons()
            selectedCount == 0 -> disableAllButtons()
            selectedCount >= 1 -> {
                enableShare()
                enableDelete()
                if (selectedCount == 1) {
                    enableRename()
                    enableCut()
                } else {
                    disableRename()
                    disableCut()
                }
            }
        }
    }

    private fun enableAllButtons() {
        enableShare()
        enableDelete()
        enableRename()
        enableCut()
    }

    private fun disableAllButtons() {
        disableShare()
        disableDelete()
        disableRename()
        disableCut()
    }

    private fun enableShare() {
        btnShare.isClickable = true
        btnShare.imageTintList = ResourcesCompat.getColorStateList(resources, R.color.grayDark, theme)
        tvShare.setTextColor(ResourcesCompat.getColorStateList(resources, R.color.grayDark, theme))
    }

    private fun disableShare() {
        btnShare.isClickable = false
        btnShare.imageTintList = ResourcesCompat.getColorStateList(resources, R.color.grayDarkDisabled, theme)
        tvShare.setTextColor(ResourcesCompat.getColorStateList(resources, R.color.grayDarkDisabled, theme))
    }

    private fun enableRename() {
        btnRename.isClickable = true
        btnRename.imageTintList = ResourcesCompat.getColorStateList(resources, R.color.grayDark, theme)
        tvRename.setTextColor(ResourcesCompat.getColorStateList(resources, R.color.grayDark, theme))
    }

    private fun disableRename() {
        btnRename.isClickable = false
        btnRename.imageTintList = ResourcesCompat.getColorStateList(resources, R.color.grayDarkDisabled, theme)
        tvRename.setTextColor(ResourcesCompat.getColorStateList(resources, R.color.grayDarkDisabled, theme))
    }

    private fun enableCut() {
        btnCut.isClickable = true
        btnCut.imageTintList = ResourcesCompat.getColorStateList(resources, R.color.grayDark, theme)
        tvCut.setTextColor(ResourcesCompat.getColorStateList(resources, R.color.grayDark, theme))
    }

    private fun disableCut() {
        btnCut.isClickable = false
        btnCut.imageTintList = ResourcesCompat.getColorStateList(resources, R.color.grayDarkDisabled, theme)
        tvCut.setTextColor(ResourcesCompat.getColorStateList(resources, R.color.grayDarkDisabled, theme))
    }

    private fun enableDelete() {
        btnDelete.isClickable = true
        btnDelete.imageTintList = ResourcesCompat.getColorStateList(resources, R.color.grayDark, theme)
        tvDelete.setTextColor(ResourcesCompat.getColorStateList(resources, R.color.grayDark, theme))
    }

    private fun disableDelete() {
        btnDelete.isClickable = false
        btnDelete.imageTintList = ResourcesCompat.getColorStateList(resources, R.color.grayDarkDisabled, theme)
        tvDelete.setTextColor(ResourcesCompat.getColorStateList(resources, R.color.grayDarkDisabled, theme))
    }

    private fun searchDatabase(query: String) {
        activityScope.launch {
            val queryResult = withContext(Dispatchers.IO) {
                db.audioRecordDao().searchDatabase("%$query%")
            }
            records.clear()
            records.addAll(queryResult)
            mAdapter.notifyDataSetChanged()
        }
    }

    private fun fetchAll() {
        activityScope.launch {
            val queryResult = withContext(Dispatchers.IO) {
                db.audioRecordDao().getAll()
            }
            records.clear()
            records.addAll(queryResult)
            mAdapter.notifyDataSetChanged()
        }
    }

    override fun onItemClickListener(position: Int) {
        if (isInEditMode) {
            records[position].isChecked = !records[position].isChecked
            mAdapter.notifyItemChanged(position)
            updateButtonStates()
        } else {
            val audioRecord = records[position]
            val intent = Intent(this, AudioPlayerActivity::class.java).apply {
                putExtra("filepath", audioRecord.filePath)
                putExtra("filename", audioRecord.filename)
            }
            startActivity(intent)
        }
    }

    override fun onItemLongClickListener(position: Int) {
        if (!isInEditMode) {
            enterEditMode()
        }
        records[position].isChecked = !records[position].isChecked
        mAdapter.notifyItemChanged(position)
        updateButtonStates()
    }

    private fun showDeleteConfirmationDialog() {
        val builder = AlertDialog.Builder(this, R.style.DarkAlertDialog)
        builder.setTitle("Delete recording?")
        val nbRecords = records.count { it.isChecked }
        builder.setMessage("Are you sure you want to delete $nbRecords recording(s)?")

        builder.setPositiveButton("Delete") { _, _ ->
            val toDelete = records.filter { it.isChecked }.toTypedArray()
            activityScope.launch {
                withContext(Dispatchers.IO) {
                    db.audioRecordDao().delete(toDelete)
                }
                records.removeAll(toDelete)
                mAdapter.notifyDataSetChanged()
                leaveEditMode()
            }
        }

        builder.setNegativeButton("Cancel") { _, _ -> }

        val dialog = builder.create()
        dialog.show()
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }



    private fun showRenameDialog() {
        val record = records.first { it.isChecked }
        val builder = AlertDialog.Builder(this)
        val dialogView = layoutInflater.inflate(R.layout.rename_layout, null)
        builder.setView(dialogView)
        val dialog = builder.create()

        val textInput = dialogView.findViewById<TextInputEditText>(R.id.filenameInput)
        textInput.setText(record.filename)

        dialogView.findViewById<Button>(R.id.btnSave).setOnClickListener {
            val input = textInput.text.toString()
            hideKeyboard(textInput)
            if (input.isEmpty()) {
                Toast.makeText(this, "A name is required", Toast.LENGTH_LONG).show()
            } else {
                val oldFile = File(record.filePath)
                val ext = if (oldFile.extension.isNotBlank()) ".${oldFile.extension}" else ".m4a"
                val newFile = File(oldFile.parent, "$input$ext")
                
                if (newFile.exists() && newFile.absolutePath != oldFile.absolutePath) {
                    Toast.makeText(this, "Filename already exists", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }

                if (oldFile.renameTo(newFile)) {
                    record.filename = input
                    record.filePath = newFile.absolutePath
                    
                    activityScope.launch {
                        withContext(Dispatchers.IO) {
                            db.audioRecordDao().update(record)
                        }
                        mAdapter.notifyItemChanged(records.indexOf(record))
                        dialog.dismiss()
                        
                        // DELAY to fix "Frozen Bottom Bar" issue when keyboard dismisses
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            leaveEditMode()
                        }, 300)
                    }
                } else {
                    Toast.makeText(this, "Failed to rename file", Toast.LENGTH_SHORT).show()
                }
            }
        }

        dialogView.findViewById<Button>(R.id.btnCancel).setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showCutAudioDialog(record: AudioRecord) {
        val bottomSheetDialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.cut_audio_layout, null)
        bottomSheetDialog.setContentView(view)

        val waveformRenderer = view.findViewById<WaveformRendererView>(R.id.waveformRenderer)
        val rangeSlider = view.findViewById<com.google.android.material.slider.RangeSlider>(R.id.rangeSlider)
        val tvCutStart = view.findViewById<TextView>(R.id.tvCutStart)
        val tvCutEnd = view.findViewById<TextView>(R.id.tvCutEnd)
        val btnCutCancel = view.findViewById<Button>(R.id.btnCutCancel)
        val btnCutSave = view.findViewById<Button>(R.id.btnCutSave)

        waveformRenderer.loadAudio(record.filePath)

        val totalDurationMs = getAudioDurationMs(record.filePath)
        if (totalDurationMs <= 0) {
            Toast.makeText(this, "Cannot process this audio file", Toast.LENGTH_SHORT).show()
            return
        }

        rangeSlider.valueFrom = 0f
        rangeSlider.valueTo = totalDurationMs.toFloat()
        rangeSlider.values = listOf(0f, totalDurationMs.toFloat())

        rangeSlider.addOnChangeListener { slider, _, _ ->
            val values = slider.values
            val startMs = values[0].toLong()
            val endMs = values[1].toLong()
            tvCutStart.text = formatDuration(startMs)
            tvCutEnd.text = formatDuration(endMs)
        }

        tvCutStart.text = formatDuration(0)
        tvCutEnd.text = formatDuration(totalDurationMs)

        btnCutCancel.setOnClickListener { bottomSheetDialog.dismiss() }
        
        btnCutSave.setOnClickListener {
            val startMs = rangeSlider.values[0].toLong()
            val endMs = rangeSlider.values[1].toLong()
            
            if (endMs - startMs < 1000) {
                Toast.makeText(this, "Cut duration must be at least 1 second", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            
            val newFilename = record.filename + "_cut"
            val oldFile = File(record.filePath)
            val ext = if (oldFile.extension.isNotBlank()) ".${oldFile.extension}" else ".m4a"
            val newFile = File(oldFile.parent, "$newFilename$ext")
            
            bottomSheetDialog.dismiss()
            Toast.makeText(this, "Cutting audio...", Toast.LENGTH_SHORT).show()
            
            activityScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val success = AudioTrimmer.trimAudio(record.filePath, newFile.absolutePath, startMs, endMs)
                if (success) {
                    android.media.MediaScannerConnection.scanFile(this@GalleryActivity, arrayOf(newFile.absolutePath), null, null)
                    
                    val newRecord = AudioRecord(
                        filename = newFilename,
                        filePath = newFile.absolutePath,
                        timestamp = java.util.Date().time,
                        duration = formatDuration(endMs - startMs),
                        ampsPath = record.ampsPath
                    )
                    db.audioRecordDao().insert(newRecord)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@GalleryActivity, "Audio cut successfully!", Toast.LENGTH_SHORT).show()
                        fetchAll()
                        leaveEditMode()
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@GalleryActivity, "Failed to cut audio", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
        
        bottomSheetDialog.show()
    }
    
    private fun getAudioDurationMs(filePath: String): Long {
        try {
            val retriever = android.media.MediaMetadataRetriever()
            retriever.setDataSource(filePath)
            val time = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
            val timeInMillisec = time?.toLong() ?: 0
            retriever.release()
            return timeInMillisec
        } catch(e: Exception) {
            return 0L
        }
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSeconds = durationMs / 1000
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format("%02d:%02d", minutes, seconds)
    }

    override fun onDestroy() {
        super.onDestroy()
        activityScope.cancel()
    }
}
