package com.revapps.stereorecorder

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Rect
import android.media.MediaRecorder
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.*
import android.preference.PreferenceManager
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.ConsumeParams
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import com.google.android.gms.ads.MobileAds
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.revapps.stereorecorder.R

const val REQUEST_CODE = 200

class MainActivity : AppCompatActivity(), Timer.OnTimerTickListener {

    private lateinit var amplitudes: ArrayList<Float>
    private var permissions = mutableListOf(
        Manifest.permission.RECORD_AUDIO
        // WRITE_EXTERNAL_STORAGE is ignored on SDK 36; keep only if you still support SDK <= 28
    ).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()
    private var permissionGranted = false

    private lateinit var recorder: MediaRecorder
    private var dirPath = ""
    private var filename = ""
    private var isRecording = false
    private var isPaused = false

    private var duration = ""
    private var isSaving = false

    private val coroutineScope = CoroutineScope(Dispatchers.Main + Job())

    private lateinit var vibrator: Vibrator
    private lateinit var timer: Timer
    private lateinit var db: AppDatabase
    private lateinit var bottomSheetBehavior: BottomSheetBehavior<LinearLayout>
    private lateinit var sharedPreferences: SharedPreferences
    private lateinit var wakeLock: PowerManager.WakeLock
    private lateinit var billingClient: BillingClient

    private val removeAdsProductId = "remove_ads_premium"
    private val tipCoffeeProductId = "tip_coffee"
    private val tipPizzaProductId = "tip_pizza"
    private val tipDinnerProductId = "tip_dinner"

    private val CHANNEL_ID = "recording_service_channel"

    // UI elements
    private lateinit var btnRecord: ImageButton
    private lateinit var btnList: ImageButton
    private lateinit var btnDone: ImageButton
    private lateinit var btnCancel: Button
    private lateinit var btnOk: Button
    private lateinit var btnDelete: ImageButton
    private lateinit var supportButton: Button
    private lateinit var bottomSheet: LinearLayout
    private lateinit var bottomSheetBG: View
    private lateinit var filenameInput: EditText
    private lateinit var tvTimer: TextView
    private lateinit var waveformView: WaveformView
    private lateinit var themeSwitch: Switch
    private lateinit var bitRateInput: EditText
    private lateinit var sampleRateInput: EditText
    private lateinit var saveSettingsButton: Button
    private lateinit var backButton: Button
    private lateinit var settingsButton: ImageButton



    //private lateinit var adView: AdView

    // Flag to track if we're waiting for permission result
    private var waitingForPermissionResult = false
    // Action to take after permission is granted
    private var pendingAction: (() -> Unit)? = null
    private var amplitudeReceiver: BroadcastReceiver? = null
    private var serviceStoppedReceiver: BroadcastReceiver? = null
    /**
     * Helper function to show a custom toast with the app icon
     * Positioned above the record button
     */
    private fun showCustomToast(message: String, duration: Int = Toast.LENGTH_SHORT) {
        val inflater = layoutInflater
        val layout = inflater.inflate(R.layout.custom_toast, null)

        val text = layout.findViewById<TextView>(R.id.toast_text)
        text.text = message

        val toast = Toast(applicationContext)
        // Change gravity to TOP and adjust Y offset to position above the record button
        toast.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL, 0, 290)
        toast.duration = duration
        toast.view = layout
        toast.show()
    }

    private fun isInReviewMode(): Boolean {
        // You can toggle this with a BuildConfig flag or remote config
        // For now, let's always assume we're in review mode for Google Play
        return true
    }

    private fun logDeviceInfo() {
        Log.i("DeviceInfo", "Model: ${Build.MODEL}")
        Log.i("DeviceInfo", "Manufacturer: ${Build.MANUFACTURER}")
        Log.i("DeviceInfo", "Android Version: ${Build.VERSION.RELEASE}")
        Log.i("DeviceInfo", "SDK Level: ${Build.VERSION.SDK_INT}")

        // Log if microphone is available
        val pm = packageManager
        val hasMic = pm.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)
        Log.i("DeviceInfo", "Has Microphone: $hasMic")

        // Log permissions status
        Log.i("DeviceInfo", "RECORD_AUDIO permission: ${
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
        }")
        Log.i("DeviceInfo", "WRITE_EXTERNAL_STORAGE permission: ${
            ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
                    PackageManager.PERMISSION_GRANTED
        }")
    }





    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Log device info at startup for debugging
        logDeviceInfo()

        // Set uncaught exception handler to log crashes
        Thread.setDefaultUncaughtExceptionHandler { thread, exception ->
            Log.e("UncaughtException", "Uncaught exception in thread: ${thread.name}", exception)
            // You could also save this to a file or send to a crash reporting service
        }

        setContentView(R.layout.activity_main)

        val mainLayout = findViewById<View>(R.id.mainLayout)
        if (mainLayout != null) {
            ViewCompat.setOnApplyWindowInsetsListener(mainLayout) { view, insets ->
                val systemBars = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
                )
                view.updatePadding(
                    left = systemBars.left,
                    top = systemBars.top,
                    right = systemBars.right,
                    bottom = systemBars.bottom
                )
                insets
            }
        }

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this)




        // adView = findViewById(R.id.adView)
        //  val adRequest = AdRequest.Builder().build()
        //  adView.loadAd(adRequest)

        initializeViews()
        initializeDatabase()
        initializeThemeSwitch()
        initializeBottomSheet()
        initializeRecorder()
        initializeNotificationChannel()

        // Check permissions early
        checkPermissions()
        supportButton.setOnClickListener {
            showSupportPopup()
        }

        // If not granted, show an informational Toast without requesting yet
        if (!permissionGranted) {
            showCustomToast(
                "Tap the record button to start recording",
                Toast.LENGTH_LONG
            )
        }


/* dead code */ /*
                AppOpenAdManager.isBillingFlowActive = false
                AppOpenAdManager.lastPurchaseTime = System.currentTimeMillis()
//                // handle purchases
//            }
//            .enablePendingPurchases()
//            .build()
//
//        billingClient.startConnection(object : BillingClientStateListener {
//            override fun onBillingSetupFinished(result: BillingResult) {
//                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
//                    Log.d("Billing", "Connected")
//                }
//            }
//            override fun onBillingServiceDisconnected() {}
// */
        MobileAds.initialize(this) {}

        if (isPremiumUser()) {
            hideAds()
        } else {
            val adView: AdView = findViewById(R.id.adView)
            val adRequest = AdRequest.Builder().build()
            adView.loadAd(adRequest)
        }

        initializeBillingClient()
        /* old billing init replaced */
        /*
        adView.loadAd(adRequest)

        val pendingPurchasesParams = PendingPurchasesParams.newBuilder()
            .enableOneTimeProducts()
            .build()

        billingClient = BillingClient.newBuilder(this)
            .setListener { billingResult, purchases ->
                AppOpenAdManager.isBillingFlowActive = false
                AppOpenAdManager.lastPurchaseTime = System.currentTimeMillis()
                if (billingResult.responseCode == BillingClient.BillingResponseCode.OK && purchases != null) {
                    for (purchase in purchases) {
                        if (purchase.products.contains(removeAdsProductId)) {
                            // Save premium state
                            getSharedPreferences("prefs", MODE_PRIVATE)
                                .edit().putBoolean("isPremium", true).apply()
                            hideAds()
                            acknowledgePurchase(purchase)
                        } else if (purchase.products.any { it in listOf(tipCoffeeProductId, tipPizzaProductId, tipDinnerProductId) }) {
                            runOnUiThread {
                        Toast.makeText(this@MainActivity, "Thanks for the tip! 💖", Toast.LENGTH_LONG).show()
                    }
                            consumePurchase(purchase)
                        }
                    }
                }
            }
            .enablePendingPurchases(pendingPurchasesParams)
            .build()

        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    Log.d("Billing", "Billing client connected")
                }
            }

            override fun onBillingServiceDisconnected() {
                Log.w("Billing", "Billing service disconnected")
            }
        })


        */

        // If in review mode, be more aggressive with permissions
        if (isInReviewMode()) {
            Log.d("ReviewMode", "App is in review mode")
            // Request permissions on startup for review purposes
            Handler(Looper.getMainLooper()).postDelayed({
                if (!permissionGranted) {
                    Log.d("ReviewMode", "Requesting permissions early for Google Play review")
                    ActivityCompat.requestPermissions(this, permissions, REQUEST_CODE)
                }
            }, 1000) // Short delay after startup
        }


        MobileAds.initialize(this) {}



        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    fun isRecording(): Boolean {
        return isRecording || isPaused
    }

    private fun isPremiumUser(): Boolean {
        return getSharedPreferences("prefs", MODE_PRIVATE).getBoolean("isPremium", false)
    }

    private fun setPremiumUser(isPremium: Boolean) {
        getSharedPreferences("prefs", MODE_PRIVATE).edit().putBoolean("isPremium", isPremium).apply()
        if (isPremium) {
            AppOpenAdManager.lastPurchaseTime = System.currentTimeMillis()
            AppOpenAdManager.instance?.dismissAndDisableAds()
            runOnUiThread {
                hideAds()
            }
        }
    }

    private fun initializeBillingClient() {
        val pendingPurchasesParams = PendingPurchasesParams.newBuilder()
            .enableOneTimeProducts()
            .build()

        billingClient = BillingClient.newBuilder(this)
            .setListener { billingResult, purchases ->
                AppOpenAdManager.isBillingFlowActive = false
                AppOpenAdManager.lastPurchaseTime = System.currentTimeMillis()
                when (billingResult.responseCode) {
                    BillingClient.BillingResponseCode.OK -> {
                        purchases?.let { handlePurchases(it) }
                    }
                    BillingClient.BillingResponseCode.ITEM_ALREADY_OWNED -> {
                        Log.d("Billing", "Item already owned. Activating premium.")
                        setPremiumUser(true)
                        queryActivePurchases()
                        runOnUiThread {
                            Toast.makeText(this@MainActivity, "Ad removal is active! 💖", Toast.LENGTH_SHORT).show()
                        }
                    }
                    BillingClient.BillingResponseCode.USER_CANCELED -> {
                        Log.d("Billing", "User canceled purchase flow")
                    }
                    else -> {
                        Log.e("Billing", "Billing listener error: ${billingResult.responseCode}, ${billingResult.debugMessage}")
                    }
                }
            }
            .enablePendingPurchases(pendingPurchasesParams)
            .enableAutoServiceReconnection()
            .build()

        connectBillingClient()
    }

    private fun connectBillingClient() {
        billingClient.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                    Log.d("Billing", "Billing client connected successfully")
                    queryActivePurchases()
                } else {
                    Log.w("Billing", "Billing setup finished with code: ${result.responseCode}, ${result.debugMessage}")
                }
            }

            override fun onBillingServiceDisconnected() {
                Log.w("Billing", "Billing service disconnected")
            }
        })
    }

    private fun queryActivePurchases(onComplete: ((Boolean) -> Unit)? = null) {
        if (!billingClient.isReady) {
            connectBillingClient()
            onComplete?.invoke(isPremiumUser())
            return
        }

        val params = QueryPurchasesParams.newBuilder()
            .setProductType(BillingClient.ProductType.INAPP)
            .build()

        billingClient.queryPurchasesAsync(params) { billingResult, purchasesList ->
            if (billingResult.responseCode == BillingClient.BillingResponseCode.OK) {
                var premiumFound = false
                for (purchase in purchasesList) {
                    if (purchase.products.contains(removeAdsProductId) &&
                        purchase.purchaseState == Purchase.PurchaseState.PURCHASED
                    ) {
                        premiumFound = true
                        setPremiumUser(true)
                        if (!purchase.isAcknowledged) {
                            acknowledgePurchase(purchase)
                        }
                    }
                }
                if (premiumFound) {
                    Log.d("Billing", "Active remove_ads_premium confirmed via Google Play")
                    setPremiumUser(true)
                }
                onComplete?.invoke(premiumFound || isPremiumUser())
            } else {
                Log.e("Billing", "Failed to query purchases: ${billingResult.debugMessage}")
                onComplete?.invoke(isPremiumUser())
            }
        }
    }

    private fun handlePurchases(purchases: List<Purchase>) {
        for (purchase in purchases) {
            if (purchase.purchaseState == Purchase.PurchaseState.PURCHASED) {
                if (purchase.products.contains(removeAdsProductId)) {
                    Log.d("Billing", "remove_ads_premium purchased!")
                    setPremiumUser(true)
                    runOnUiThread {
                        hideAds()
                        Toast.makeText(this@MainActivity, "🎉 Ads permanently removed! Thank you! 💖", Toast.LENGTH_LONG).show()
                    }
                    if (!purchase.isAcknowledged) {
                        acknowledgePurchase(purchase)
                    }
                } else if (purchase.products.any { it in listOf(tipCoffeeProductId, tipPizzaProductId, tipDinnerProductId) }) {
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Thanks for the tip! 💖", Toast.LENGTH_LONG).show()
                    }
                    consumePurchase(purchase)
                }
            } else if (purchase.purchaseState == Purchase.PurchaseState.PENDING) {
                Log.d("Billing", "Purchase is pending")
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Purchase is pending. Ads will be removed once approved.", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isPremiumUser()) {
            hideAds()
        }
    }

    private fun showSupportPopup() {
        val dialogView = layoutInflater.inflate(R.layout.dialog_premium_options, null)
        val dialog = AlertDialog.Builder(this, R.style.ModernDialogTheme)
            .setView(dialogView)
            .create()

        val btnRemoveAds = dialogView.findViewById<Button>(R.id.btnRemoveAds)
        val btnRestore = dialogView.findViewById<Button?>(R.id.btnRestorePurchases)

        if (isPremiumUser()) {
            btnRemoveAds.text = "Ads Removed (Premium Active) ✅"
            btnRemoveAds.isEnabled = false
            btnRemoveAds.alpha = 0.6f
        } else {
            btnRemoveAds.setOnClickListener {
                purchaseProduct(removeAdsProductId)
                dialog.dismiss()
            }
        }

        btnRestore?.setOnClickListener {
            Toast.makeText(this, "Checking Google Play for past purchases...", Toast.LENGTH_SHORT).show()
            queryActivePurchases { isPrem ->
                runOnUiThread {
                    if (isPrem) {
                        Toast.makeText(this, "Premium restored! Ads removed. 💖", Toast.LENGTH_LONG).show()
                        btnRemoveAds.text = "Ads Removed (Premium Active) ✅"
                        btnRemoveAds.isEnabled = false
                        btnRemoveAds.alpha = 0.6f
                    } else {
                        Toast.makeText(this, "No active premium purchase found for this account.", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }

        dialogView.findViewById<Button>(R.id.btnTipCoffee).setOnClickListener {
            purchaseProduct(tipCoffeeProductId)
            dialog.dismiss()
        }
        dialogView.findViewById<Button>(R.id.btnTipPizza).setOnClickListener {
            purchaseProduct(tipPizzaProductId)
            dialog.dismiss()
        }
        dialogView.findViewById<Button>(R.id.btnTipDinner).setOnClickListener {
            purchaseProduct(tipDinnerProductId)
            dialog.dismiss()
        }

        dialog.show()
    }

    /* old popup removed */ /*
        val dialogView = layoutInflater.inflate(R.layout.dialog_premium_options, null)
        val dialog = AlertDialog.Builder(this, R.style.ModernDialogTheme)
            .setView(dialogView)
            .create()

        dialogView.findViewById<Button>(R.id.btnRemoveAds).setOnClickListener {
            purchaseProduct(removeAdsProductId)
            dialog.dismiss()
        }
        dialogView.findViewById<Button>(R.id.btnTipCoffee).setOnClickListener {
            purchaseProduct(tipCoffeeProductId)
            dialog.dismiss()
        }
        dialogView.findViewById<Button>(R.id.btnTipPizza).setOnClickListener {
            purchaseProduct(tipPizzaProductId)
            dialog.dismiss()
        }
        dialogView.findViewById<Button>(R.id.btnTipDinner).setOnClickListener {
            purchaseProduct(tipDinnerProductId)
            dialog.dismiss()
        }

        dialog.show()
    }


    */

    private fun purchaseProduct(productId: String) {
        AppOpenAdManager.isBillingFlowActive = true
        if (!billingClient.isReady) {
            connectBillingClient()
            Toast.makeText(this, "Connecting to Google Play. Please try again in a moment.", Toast.LENGTH_SHORT).show()
            return
        }

        val productDetailsParams = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(productId)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()

        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(listOf(productDetailsParams))
            .build()

        billingClient.queryProductDetailsAsync(params) { result, queryProductDetailsResult ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val productDetailsList = queryProductDetailsResult.productDetailsList
                if (!productDetailsList.isNullOrEmpty()) {
                    val productDetails = productDetailsList[0]

                    val flowParams = BillingFlowParams.newBuilder()
                        .setProductDetailsParamsList(
                            listOf(
                                BillingFlowParams.ProductDetailsParams.newBuilder()
                                    .setProductDetails(productDetails)
                                    .build()
                            )
                        )
                        .build()

                    billingClient.launchBillingFlow(this, flowParams)
                } else {
                    Log.e("Billing", "Product not found: $productId")
                    runOnUiThread {
                        Toast.makeText(this, "Product not available in Google Play Console yet.", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                Log.e("Billing", "Product query failed for $productId: ${result.debugMessage}")
            }
        }
    }

    /* old purchaseProduct replaced */ /*
        val productDetailsParams = QueryProductDetailsParams.Product.newBuilder()
            .setProductId(productId)
            .setProductType(BillingClient.ProductType.INAPP)
            .build()

        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(listOf(productDetailsParams))
            .build()

        billingClient.queryProductDetailsAsync(params) { result, queryProductDetailsResult ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                val productDetailsList = queryProductDetailsResult.productDetailsList
                if (!productDetailsList.isNullOrEmpty()) {
                    val productDetails = productDetailsList[0]

                    val flowParams = BillingFlowParams.newBuilder()
                        .setProductDetailsParamsList(
                            listOf(
                                BillingFlowParams.ProductDetailsParams.newBuilder()
                                    .setProductDetails(productDetails)
                                    .build()
                            )
                        )
                        .build()

                    billingClient.launchBillingFlow(this, flowParams)
                } else {
                    Log.e("Billing", "Product not found: $productId")
                }
            } else {
                Log.e("Billing", "Product query failed for $productId: ${result.debugMessage}")
            }
        }
    }


    */

    private fun acknowledgePurchase(purchase: Purchase) {
        if (purchase.isAcknowledged) return
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        billingClient.acknowledgePurchase(params) { result ->
            if (result.responseCode == BillingClient.BillingResponseCode.OK) {
                Log.d("Billing", "Purchase acknowledged successfully")
            } else {
                Log.e("Billing", "Failed to acknowledge purchase: ${result.debugMessage}")
            }
        }
    }

    /* old acknowledgePurchase replaced */ /*
        val params = AcknowledgePurchaseParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        billingClient.acknowledgePurchase(params) {}
    }
    */

    private fun hideAds() {
        runOnUiThread {
            try {
                val adView = findViewById<AdView?>(R.id.adView)
                adView?.visibility = View.GONE
                adView?.pause()
                adView?.destroy()
                (adView?.parent as? android.view.ViewGroup)?.removeView(adView)
            } catch (_: Exception) {}
        }
    }

    private fun consumePurchase(purchase: Purchase) {
        val params = ConsumeParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        billingClient.consumeAsync(params) { _, _ -> }
    }

    /* old hideAds removed */ /*
        val adView = findViewById<AdView>(R.id.adView)
        adView?.visibility = View.GONE
    }

    private fun consumePurchase(purchase: Purchase) {
        val params = ConsumeParams.newBuilder()
            .setPurchaseToken(purchase.purchaseToken)
            .build()
        billingClient.consumeAsync(params) { _, _ -> }
    }



    */

    private fun initializeViews() {
        btnRecord = findViewById(R.id.btnRecord)
        btnList = findViewById(R.id.btnList)
        btnDone = findViewById(R.id.btnDone)
        btnCancel = findViewById(R.id.btnCancel)
        btnOk = findViewById(R.id.btnOk)
        btnDelete = findViewById(R.id.btnDelete)
        // bottom sheet initialized in showSaveDialog()
        tvTimer = findViewById(R.id.tvTimer)
        waveformView = findViewById(R.id.waveformView)
        themeSwitch = findViewById(R.id.themeSwitch)
        supportButton = findViewById(R.id.btnSupport)
        settingsButton = findViewById(R.id.btnSettings)
        settingsButton.setOnClickListener {
            showSettingsDialog()
        }
        // Controlled sensitivity: speech creates clear waves without hitting the peak
        waveformView.setGain(0.8f)
        waveformView.setCurve(1.0f)
    }
    private fun registerServiceStoppedReceiver() {
        // Clean up any previous registration
        serviceStoppedReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }

        serviceStoppedReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == "com.revapps.stereorecorder.SERVICE_STOPPED") {
                    Log.d("MainActivity", "Recording service stopped")
                    runOnUiThread {
                        if (isRecording || isPaused) {
                            // Update UI and state
                            timer.stop()
                            isRecording = false
                            isPaused = false
                            resetUIAfterStop()
                            showCustomToast("Recording stopped", Toast.LENGTH_SHORT)
                        }
                    }
                }
            }
        }

        val filter = IntentFilter("com.revapps.stereorecorder.SERVICE_STOPPED")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(serviceStoppedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(serviceStoppedReceiver, filter)
        }
    }









    override fun onStart() {
        super.onStart()

        // 1. Direct in-memory listener (instant, zero overhead, never blocked)
        RecordingService.onAmplitudeListener = { l, r ->
            runOnUiThread {
                waveformView.addStereoAmplitude(l.toFloat(), r.toFloat())
            }
        }

        // 2. Broadcast receiver fallback
        val filter = IntentFilter("com.revapps.stereorecorder.STEREO_AMPLITUDE")
        amplitudeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val l = intent?.getIntExtra("ampL", 0)?.toFloat() ?: 0f
                val r = intent?.getIntExtra("ampR", 0)?.toFloat() ?: 0f
                waveformView.addStereoAmplitude(l, r)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(amplitudeReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(amplitudeReceiver, filter)
        }
    }

    override fun onStop() {
        super.onStop()
        RecordingService.onAmplitudeListener = null
        amplitudeReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        amplitudeReceiver = null
    }


    private fun checkPermissions() {
        permissionGranted = permissions.all {
            ActivityCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

        if (!permissionGranted) {
            // We don't immediately request permissions on app start
            // Will request when user tries to use a feature requiring permissions
            Log.d("MainActivity", "Permissions not granted yet")
        } else {
            Log.d("MainActivity", "All permissions already granted")
        }
    }

    private fun requestPermissionsIfNeeded(onPermissionGranted: () -> Unit) {
        if (permissionGranted) {
            // Permissions already granted, proceed with action
            onPermissionGranted()
            return
        }

        // Show toast to inform user about permissions being requested
        showCustomToast(
            "Requesting microphone and storage access...",
            Toast.LENGTH_SHORT
        )

        // Always request permissions immediately, making the flow more direct
        waitingForPermissionResult = true
        pendingAction = onPermissionGranted
        ActivityCompat.requestPermissions(this, permissions, REQUEST_CODE)
    }

    private fun initializeDatabase() {
        db = AppDatabase.getInstance(this)
    }

    private fun initializeThemeSwitch() {
        themeSwitch.isChecked = isNightModeEnabled()
        updateSwitchIcon(themeSwitch.isChecked)

        themeSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
                saveNightModeState(true)
            } else {
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO)
                saveNightModeState(false)
            }
            updateSwitchIcon(isChecked)
            recreate()
        }
    }

    private fun tempRecordingFile(): File {
        val format = sharedPreferences.getString("AudioFormat", "m4a") ?: "m4a"
        val withExt = File("$dirPath$filename.$format")
        if (withExt.exists()) return withExt
        for (candidate in listOf("m4a", "wav", "3gp", "mp3")) {
            val f = File("$dirPath$filename.$candidate")
            if (f.exists()) return f
        }
        return if (withExt.exists()) withExt else File("$dirPath$filename")
    }

    private fun initializeBottomSheet() {
        btnRecord.setOnClickListener {
            // Visual feedback first - always happens
            provideButtonFeedback(btnRecord)

            // Log attempt
            Log.d("MainActivity", "Record button clicked. isRecording=$isRecording, isPaused=$isPaused")

            if (!permissionGranted) {
                Log.d("MainActivity", "Permissions not granted, requesting...")
            }

            requestPermissionsIfNeeded {
                Log.d("MainActivity", "Permissions granted, proceeding with recording action")
                when {
                    isPaused -> {
                        Log.d("MainActivity", "Resuming recording")
                        resumeRecorder()
                    }
                    isRecording -> {
                        Log.d("MainActivity", "Pausing recording")
                        pauseRecorder()
                    }
                    else -> {
                        Log.d("MainActivity", "Starting new recording")
                        startRecording()
                    }
                }
                // Provide haptic feedback
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(50)
                }
            }
        }

        btnList.setOnClickListener {
            // Visual feedback
            provideButtonFeedback(btnList)

            requestPermissionsIfNeeded {
                startActivity(Intent(this, GalleryActivity::class.java))
            }
        }

        btnDone.setOnClickListener {
            // Visual feedback
            provideButtonFeedback(btnDone)

            stopRecorder()
            showCustomToast("Recording saved", Toast.LENGTH_SHORT)
            showSaveDialog()
        }

        btnDelete.setOnClickListener {
            // Visual feedback
            provideButtonFeedback(btnDelete)

            stopRecorder()
            tempRecordingFile().delete()
            showCustomToast("Recording deleted", Toast.LENGTH_SHORT)
        }

        btnDelete.isClickable = false
    }

    private fun showSaveDialog() {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.bottom_sheet, null)
        dialog.setContentView(view)

        ViewCompat.setOnApplyWindowInsetsListener(view) { v, windowInsets ->
            val imeHeight = windowInsets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            val navHeight = windowInsets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, maxOf(imeHeight, navHeight) + 16)
            windowInsets
        }

        val input = view.findViewById<TextInputEditText>(R.id.filenameInput)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancel)
        val btnOk = view.findViewById<MaterialButton>(R.id.btnOk)

        input.setText(filename)
        input.selectAll()
        input.requestFocus()

        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        Handler(Looper.getMainLooper()).postDelayed({
            imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }, 150)

        btnCancel.setOnClickListener {
            val confirmDialog = AlertDialog.Builder(this)
                .setTitle("Delete recording?")
                .setMessage("Are you sure? This will permanently delete the recording.")
                .setPositiveButton("Delete") { _, _ ->
                    tempRecordingFile().delete()
                    dialog.dismiss()
                    showCustomToast("Recording deleted", Toast.LENGTH_SHORT)
                }
                .setNegativeButton("Keep") { d, _ -> d.dismiss() }
                .create().apply {
                    setCanceledOnTouchOutside(false)
                    setCancelable(false)
                    setOnShowListener {
                        val color = androidx.core.content.res.ResourcesCompat.getColor(
                            resources, R.color.grayDark, theme
                        )
                        getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(color)
                        getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(color)
                    }
                }
            confirmDialog.show()
        }

        btnOk.setOnClickListener {
            if (isSaving) return@setOnClickListener
            isSaving = true
            btnOk.isEnabled = false

            val customName = input.text.toString().ifBlank { filename }
            dialog.dismiss()
            save(customName)

            Handler(Looper.getMainLooper()).postDelayed({
                isSaving = false
                btnOk.isEnabled = true
            }, 1000)
        }

        dialog.setCanceledOnTouchOutside(false)
        dialog.setCancelable(false)
        dialog.show()
    }

    // Helper function for consistent button feedback
    private fun provideButtonFeedback(button: View) {
        button.alpha = 0.7f
        Handler(Looper.getMainLooper()).postDelayed({
            button.alpha = 1.0f
        }, 200)
    }

    private fun initializeRecorder() {
        timer = Timer(this)
        vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
    }



    private fun initializeNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Recording Service",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun toggleBottomSheetVisibility(visible: Boolean) {
        bottomSheetBG.visibility = if (visible) View.VISIBLE else View.GONE
        bottomSheetBG.isClickable = visible
        if (!visible) {
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        bottomSheet.visibility = View.GONE
    
        } else {
            bottomSheet.visibility = View.VISIBLE
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_EXPANDED
        }
    }

    private fun setThemeSwitchEnabled(enabled: Boolean) {
        themeSwitch.isEnabled = enabled
        themeSwitch.isClickable = enabled
    }

    private fun updateButtonVisibility(recording: Boolean, paused: Boolean) {
        btnDone.visibility = if (recording && !paused) View.VISIBLE else View.GONE
        btnList.visibility = if (!recording) View.VISIBLE else View.GONE
        btnDelete.isClickable = recording
        btnDelete.setImageResource(if (recording) R.drawable.ic_delete else R.drawable.ic_delete_disabled)
        btnRecord.setImageResource(if (recording) R.drawable.ic_pause else R.drawable.ic_record)
    }

    private fun showSettingsDialog() {
        if (isRecording || isPaused) {
            showCustomToast("Cannot change settings while recording", Toast.LENGTH_SHORT)
            return
        }

        val dialog = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.settings, null)
        dialog.setContentView(view)

        val rgFormat = view.findViewById<android.widget.RadioGroup>(R.id.rgFormat)
        val rbM4a = view.findViewById<android.widget.RadioButton>(R.id.rbM4a)
        val rbWav = view.findViewById<android.widget.RadioButton>(R.id.rbWav)
        val rbMp3 = view.findViewById<RadioButton>(R.id.rbMp3)
        val rb3gp = view.findViewById<android.widget.RadioButton>(R.id.rb3gp)

        val seekBarGainDb = view.findViewById<android.widget.SeekBar>(R.id.seekBarGainDb)
        val tvGainDbValue = view.findViewById<TextView>(R.id.tvGainDbValue)

        val rgSampleRate = view.findViewById<android.widget.RadioGroup>(R.id.rgSampleRate)
        val rb44100 = view.findViewById<android.widget.RadioButton>(R.id.rb44100)
        val rb48000 = view.findViewById<android.widget.RadioButton>(R.id.rb48000)

        val rgBitRate = view.findViewById<android.widget.RadioGroup>(R.id.rgBitRate)
        val rb128k = view.findViewById<android.widget.RadioButton>(R.id.rb128k)
        val rb192k = view.findViewById<android.widget.RadioButton>(R.id.rb192k)
        val rb256k = view.findViewById<android.widget.RadioButton>(R.id.rb256k)

        val saveBtn = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.saveSettingsButton)
        val backBtn = view.findViewById<ImageButton>(R.id.backButton)

        val currentFormat = sharedPreferences.getString("AudioFormat", "m4a") ?: "m4a"
        when (currentFormat) {
            "wav" -> rbWav.isChecked = true
            "mp3" -> rbMp3.isChecked = true
            "3gp" -> rb3gp.isChecked = true
            else -> rbM4a.isChecked = true
        }

        val currentGainDb = sharedPreferences.getInt("GainDb", 0)
        seekBarGainDb.progress = currentGainDb
        tvGainDbValue.text = if (currentGainDb == 0) "+0 dB (Normal)" else "+$currentGainDb dB"

        val currentSampleRate = sharedPreferences.getInt("SampleRate", 44100)
        if (currentSampleRate == 48000) rb48000.isChecked = true else rb44100.isChecked = true

        val currentBitRate = sharedPreferences.getInt("BitRate", 128000)
        when (currentBitRate) {
            192000 -> rb192k.isChecked = true
            256000 -> rb256k.isChecked = true
            else -> rb128k.isChecked = true
        }

        seekBarGainDb.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                tvGainDbValue.text = if (progress == 0) "+0 dB (Normal)" else "+$progress dB"
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        saveBtn.setOnClickListener {
            val selectedFormat = when (rgFormat.checkedRadioButtonId) {
                R.id.rbWav -> "wav"
                R.id.rbMp3 -> "mp3"
                R.id.rb3gp -> "3gp"
                else -> "m4a"
            }
            val selectedGain = seekBarGainDb.progress
            val selectedSampleRate = if (rgSampleRate.checkedRadioButtonId == R.id.rb48000) 48000 else 44100
            val selectedBitRate = when (rgBitRate.checkedRadioButtonId) {
                R.id.rb192k -> 192000
                R.id.rb256k -> 256000
                else -> 128000
            }

            sharedPreferences.edit().apply {
                putString("AudioFormat", selectedFormat)
                putInt("GainDb", selectedGain)
                putInt("SampleRate", selectedSampleRate)
                putInt("BitRate", selectedBitRate)
                apply()
            }

            dialog.dismiss()
            showCustomToast("Settings saved: ${selectedFormat.uppercase()}, +${selectedGain}dB", Toast.LENGTH_SHORT)
        }

        backBtn.setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    /* legacy settings removed






            apply()
        }

        bottomSheetBG.visibility = View.GONE
        bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        bottomSheet.visibility = View.GONE



    }

    */

    private fun isNightModeEnabled(): Boolean {
        val nightModeFlags = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
        return nightModeFlags == android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    private fun saveNightModeState(isEnabled: Boolean) {
        val sharedPreferences = getSharedPreferences("ThemePrefs", MODE_PRIVATE)
        val editor = sharedPreferences.edit()
        editor.putBoolean("NightMode", isEnabled)
        editor.apply()
    }

    private fun updateSwitchIcon(isNightMode: Boolean) {
        val iconRes = if (isNightMode) R.drawable.moon20 else R.drawable.ic_sun
        themeSwitch.thumbDrawable = getDrawable(iconRes)
    }

    private fun save(customName: String? = null) {
        val newFilename = customName ?: filename
        val musicDirPath =
            "${Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)}/Stereo_RecorderPro/"
        val audioRecordingsDir = File(musicDirPath)
        if (!audioRecordingsDir.exists() && !audioRecordingsDir.mkdirs()) {
            showCustomToast("Failed to create directory", Toast.LENGTH_SHORT)
            return
        }

        val oldFile = tempRecordingFile()
        val ext = if (oldFile.extension.isNotBlank()) oldFile.extension else "m4a"

        // Check if old file exists
        if (!oldFile.exists()) {
            showCustomToast("Recording file not found", Toast.LENGTH_SHORT)
            Log.e("MainActivity", "Old file does not exist: ${oldFile.absolutePath}")
            return
        }

        val newFile = File("$musicDirPath$newFilename.$ext")

        // Check if destination already exists (prevent duplicates)
        if (newFile.exists()) {
            showCustomToast("File already exists", Toast.LENGTH_SHORT)
            Log.w("MainActivity", "Destination file already exists: ${newFile.absolutePath}")
            return
        }

        if (!oldFile.renameTo(newFile)) {
            showCustomToast("Failed to move file", Toast.LENGTH_SHORT)
            return
        }

        MediaScannerConnection.scanFile(this, arrayOf(newFile.absolutePath), null, null)

        val record = AudioRecord(
            filename = newFilename,
            filePath = newFile.absolutePath,
            timestamp = Date().time,
            duration = duration,
            ampsPath = "$musicDirPath$newFilename"
        )

        coroutineScope.launch(Dispatchers.IO) {
            try {
                // Check if this exact record already exists in the database
                val existing = db.audioRecordDao().getAll().firstOrNull {
                    it.filePath == record.filePath
                }

                if (existing != null) {
                    Log.w("MainActivity", "Record already exists in database: ${record.filePath}")
                    withContext(Dispatchers.Main) {
                        showCustomToast("Recording already saved", Toast.LENGTH_SHORT)
                    }
                    return@launch
                }

                db.audioRecordDao().insert(record)
                withContext(Dispatchers.Main) {
                    showCustomToast("Recording saved", Toast.LENGTH_SHORT)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    showCustomToast("Error saving to database: ${e.message}", Toast.LENGTH_SHORT)
                }
            }
        }
    }

    private fun dismiss() {
        val serviceIntent = Intent(this, RecordingService::class.java)

        bottomSheetBG.visibility = View.GONE
        setThemeSwitchEnabled(true)
        settingsButton.isEnabled = true
        settingsButton.alpha = 1.0f
        stopService(serviceIntent)
        hideKeyboard(filenameInput)

        Handler(Looper.getMainLooper()).postDelayed({
            toggleBottomSheetVisibility(false)
            bottomSheetBehavior.state = BottomSheetBehavior.STATE_HIDDEN
        bottomSheet.visibility = View.GONE
    
        }, 300)
    }

    private fun hideKeyboard(view: View) {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(view.windowToken, 0)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)

        if (requestCode == REQUEST_CODE) {
            waitingForPermissionResult = false

            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                permissionGranted = true
                Log.d("MainActivity", "All permissions granted, executing pending action")

                // Add a slight delay to ensure UI has updated
                Handler(Looper.getMainLooper()).postDelayed({
                    // Execute pending action if exists
                    pendingAction?.invoke()
                    pendingAction = null
                }, 100)
            } else {
                permissionGranted = false
                Log.d("MainActivity", "Permissions denied")

                // Check if user clicked "Don't ask again"
                val permanentlyDenied = permissions.any {
                    !ActivityCompat.shouldShowRequestPermissionRationale(this, it)
                }

                if (permanentlyDenied) {
                    // User checked "Don't ask again", guide them to settings
                    val dialog = AlertDialog.Builder(this)
                        .setTitle("Permissions Required")
                        .setMessage("You need to grant microphone and storage permissions in Settings to use recording features.")
                        .setPositiveButton("Open Settings") { _, _ ->
                            val intent = Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                            val uri = android.net.Uri.fromParts("package", packageName, null)
                            intent.data = uri
                            startActivity(intent)
                        }
                        .setNegativeButton("Cancel", null)
                        .create()

                    // Force colored buttons
                    dialog.setOnShowListener { dialogInterface ->
                        val positiveButton = (dialogInterface as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE)
                        val negativeButton = dialogInterface.getButton(AlertDialog.BUTTON_NEGATIVE)

                        // Use a blue color that should be visible in both light and dark themes
                        positiveButton.setTextColor(Color.parseColor("#2196F3"))
                        negativeButton.setTextColor(Color.parseColor("#2196F3"))
                    }

                    dialog.show()
                } else {
                    showCustomToast("Recording requires microphone and storage access", Toast.LENGTH_SHORT)
                }
            }
        }
    }

    private fun pauseRecorder() {
        val i = Intent(this, RecordingService::class.java).apply { action = RecordingService.ACTION_PAUSE_RECORDING }
        startService(i)
        isPaused = true
        btnRecord.setImageResource(R.drawable.ic_baseline_play_arrow_24)
        timer.pause()
        waveformView.setPaused(true)

        setThemeSwitchEnabled(false)
        settingsButton.isEnabled = false
        settingsButton.alpha = 0.5f
    }


    private fun resumeRecorder() {
        val i = Intent(this, RecordingService::class.java).apply { action = RecordingService.ACTION_RESUME_RECORDING }
        startService(i)
        isPaused = false
        btnRecord.setImageResource(R.drawable.ic_pause)
        timer.start()
        waveformView.setPaused(false)
        setThemeSwitchEnabled(false)
        settingsButton.isEnabled = false
        settingsButton.alpha = 0.5f
    }

    private fun startRecording() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        val format = sharedPreferences.getString("AudioFormat", "m4a") ?: "m4a"
        val gainDb = sharedPreferences.getInt("GainDb", 0)
        val bitRate = sharedPreferences.getInt("BitRate", 128000)
        val sampleRate = sharedPreferences.getInt("SampleRate", 44100)

        val sdf = SimpleDateFormat("yyyy.MM.dd_HH.mm.ss", Locale.getDefault())
        val date = sdf.format(Date())
        filename = "audio_record_$date" // service will append .m4a

        dirPath = "${externalCacheDir?.absolutePath}/"
        File(dirPath).mkdirs()

        val serviceIntent = Intent(this, RecordingService::class.java).apply {
            action = RecordingService.ACTION_START_RECORDING
            putExtra(RecordingService.EXTRA_DIR_PATH, dirPath)
            putExtra(RecordingService.EXTRA_FILENAME, filename)
            putExtra(RecordingService.EXTRA_BIT_RATE, bitRate)
            putExtra(RecordingService.EXTRA_SAMPLE_RATE, sampleRate)
            putExtra(RecordingService.EXTRA_FORMAT, format)
            putExtra(RecordingService.EXTRA_GAIN_DB, gainDb)
            putExtra(RecordingService.EXTRA_CHANNEL_COUNT, 2)
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        registerServiceStoppedReceiver()

        isRecording = true
        isPaused = false
        timer.start()
        setThemeSwitchEnabled(false)
        settingsButton.isEnabled = false
        settingsButton.alpha = 0.5f
        btnRecord.setImageResource(R.drawable.ic_pause)
        btnDelete.isClickable = true
        btnDelete.setImageResource(R.drawable.ic_delete)
        btnList.visibility = View.GONE
        btnDone.visibility = View.VISIBLE
    }
    private fun stopRecorder() {
        val i = Intent(this, RecordingService::class.java).apply { action = RecordingService.ACTION_STOP_RECORDING }
        startService(i)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        timer.stop()
        isRecording = false
        isPaused = false
        resetUIAfterStop()
    }

    private fun resetUIAfterStop() {
        btnList.visibility = View.VISIBLE
        btnDone.visibility = View.GONE
        btnDelete.isClickable = false
        btnDelete.setImageResource(R.drawable.ic_delete_disabled)
        btnRecord.setImageResource(R.drawable.ic_record)
        setThemeSwitchEnabled(true)
        settingsButton.isEnabled = true
        settingsButton.alpha = 1.0f
        tvTimer.text = "00:00.00"

        waveformView.clear()
        waveformView.setPaused(false)
    }

    override fun onDestroy() {
        super.onDestroy()
        coroutineScope.cancel()
        serviceStoppedReceiver?.let { try { unregisterReceiver(it) } catch (_: Exception) {} }
        // Do NOT call stopService here
    }

    override fun onTimerTick(duration: String) {
        tvTimer.text = duration
        this.duration = duration.dropLast(3)
        // Amplitude comes from the service broadcast
    }
}