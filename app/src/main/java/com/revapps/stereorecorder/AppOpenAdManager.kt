package com.revapps.stereorecorder

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleObserver
import androidx.lifecycle.OnLifecycleEvent
import androidx.lifecycle.ProcessLifecycleOwner
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.appopen.AppOpenAd
import java.util.Date

/**
 * Manages App Open Ads for the application
 * Shows full-screen ads when the app is opened or resumed from background
 */
class AppOpenAdManager(
    private val application: Application,
    private val adUnitId: String
) : Application.ActivityLifecycleCallbacks, LifecycleObserver {

    private var appOpenAd: AppOpenAd? = null
    private var isLoadingAd = false
    private var loadTime: Long = 0
    private var currentActivity: Activity? = null
    private var isShowingAd = false

    companion object {
        private const val TAG = "AppOpenAdManager"
        private const val AD_TIMEOUT = 4 * 60 * 60 * 1000L // 4 hours in milliseconds
        @Volatile var isBillingFlowActive = false
        @Volatile var lastPurchaseTime = 0L
        @Volatile var instance: AppOpenAdManager? = null
    }

    init {
        instance = this
        application.registerActivityLifecycleCallbacks(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
    }

    fun dismissAndDisableAds() {
        appOpenAd = null
        isLoadingAd = false
    }

    /**
     * Lifecycle method that shows the ad when the app moves to foreground
     */
    @OnLifecycleEvent(Lifecycle.Event.ON_START)
    fun onMoveToForeground() {
        // Show the ad only if we have an activity and conditions are met
        currentActivity?.let { activity ->
            showAdIfAvailable(activity)
        }
    }

    /**
     * Check if user has premium (no ads)
     */
    private fun isPremiumUser(): Boolean {
        val prefs = application.getSharedPreferences("prefs", Application.MODE_PRIVATE)
        return prefs.getBoolean("isPremium", false)
    }

    /**
     * Check if the app is in a state where ads should NOT be shown
     */
    private fun shouldBlockAd(activity: Activity): Boolean {
        // Don't show ads if user is premium
        if (isPremiumUser()) {
            appOpenAd = null
            Log.d(TAG, "User is premium, blocking ad")
            return true
        }

        // Never show ads during or right after a purchase flow (prevents showing ad immediately after user buys)
        if (isBillingFlowActive || (System.currentTimeMillis() - lastPurchaseTime < 120_000L)) {
            Log.d(TAG, "Billing flow is active or recent, blocking ad")
            return true
        }

        // Don't show if not MainActivity
        if (activity !is MainActivity) {
            Log.d(TAG, "Not MainActivity, blocking ad")
            return true
        }

        // Check if recording is in progress
        val mainActivity = activity as? MainActivity
        if (mainActivity?.isRecording() == true) {
            Log.d(TAG, "Recording in progress, blocking ad")
            return true
        }

        return false
    }

    /**
     * Load an app open ad
     */
    fun loadAd() {
        // Don't load if already loading or if ad is already loaded and fresh
        if (isLoadingAd || isAdAvailable()) {
            return
        }

        // Don't load ads for premium users or if billing is in progress
        if (isPremiumUser() || isBillingFlowActive) {
            Log.d(TAG, "Premium or billing active, skipping ad load")
            return
        }

        isLoadingAd = true
        val request = AdRequest.Builder().build()

        AppOpenAd.load(
            application,
            adUnitId,
            request,
            AppOpenAd.APP_OPEN_AD_ORIENTATION_PORTRAIT,
            object : AppOpenAd.AppOpenAdLoadCallback() {
                override fun onAdLoaded(ad: AppOpenAd) {
                    Log.d(TAG, "App Open Ad loaded successfully")
                    appOpenAd = ad
                    isLoadingAd = false
                    loadTime = Date().time
                }

                override fun onAdFailedToLoad(loadAdError: LoadAdError) {
                    Log.e(TAG, "Failed to load App Open Ad: ${loadAdError.message}")
                    isLoadingAd = false
                }
            }
        )
    }

    /**
     * Check if ad is available and not expired
     */
    private fun isAdAvailable(): Boolean {
        return appOpenAd != null && wasLoadTimeLessThanNHoursAgo()
    }

    /**
     * Check if the ad was loaded within the timeout period
     */
    private fun wasLoadTimeLessThanNHoursAgo(): Boolean {
        val dateDifference = Date().time - loadTime
        val numMilliSecondsPerHour = AD_TIMEOUT
        return dateDifference < numMilliSecondsPerHour
    }

    /**
     * Show the app open ad if available and conditions are right
     */
    fun showAdIfAvailable(activity: Activity) {
        // Don't show if already showing an ad
        if (isShowingAd) {
            Log.d(TAG, "Ad is already showing")
            return
        }

        // Check if we should block the ad
        if (shouldBlockAd(activity)) {
            Log.d(TAG, "Ad blocked due to conditions")
            return
        }

        // Show the ad if available
        if (!isAdAvailable()) {
            Log.d(TAG, "Ad not available, loading new ad")
            loadAd()
            return
        }

        appOpenAd?.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                Log.d(TAG, "App Open Ad dismissed")
                appOpenAd = null
                isShowingAd = false
                loadAd() // Load next ad
            }

            override fun onAdFailedToShowFullScreenContent(adError: AdError) {
                Log.e(TAG, "App Open Ad failed to show: ${adError.message}")
                appOpenAd = null
                isShowingAd = false
                loadAd() // Try to load another ad
            }

            override fun onAdShowedFullScreenContent() {
                Log.d(TAG, "App Open Ad showed")
                isShowingAd = true
            }
        }

        appOpenAd?.show(activity)
    }

    // Activity Lifecycle Callbacks
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}

    override fun onActivityStarted(activity: Activity) {
        if (!isShowingAd) {
            currentActivity = activity
        }
    }

    override fun onActivityResumed(activity: Activity) {
        currentActivity = activity
    }

    override fun onActivityPaused(activity: Activity) {}

    override fun onActivityStopped(activity: Activity) {}

    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}

    override fun onActivityDestroyed(activity: Activity) {
        if (currentActivity == activity) {
            currentActivity = null
        }
    }
}
