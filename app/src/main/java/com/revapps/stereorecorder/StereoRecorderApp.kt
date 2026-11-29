package com.revapps.stereorecorder

import android.app.Application
import com.google.android.gms.ads.MobileAds

/**
 * Application class for Stereo Recorder
 * Initializes App Open Ads and other app-wide components
 */
class StereoRecorderApp : Application() {

    private lateinit var appOpenAdManager: AppOpenAdManager

    override fun onCreate() {
        super.onCreate()

        // Initialize Mobile Ads SDK
        MobileAds.initialize(this) {}

        // Initialize App Open Ad Manager
        appOpenAdManager = AppOpenAdManager(
            this,
            "ca-app-pub-4394221988524427/5443884700"
        )

        // Load the first app open ad
        appOpenAdManager.loadAd()
    }
}