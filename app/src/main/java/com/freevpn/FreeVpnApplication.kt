package com.freevpn

import android.app.Application
import com.google.android.gms.ads.MobileAds

/**
 * Initializes the Google Mobile Ads SDK once at process start so every
 * AdView / AdLoader created later shares the same initialized SDK instance.
 *
 * The APPLICATION_ID is declared in the manifest (<application> meta-data) and
 * is resolved by the SDK automatically, so the ID never has to be hard-coded
 * here. Keeping initialization in a dedicated Application class (rather than in
 * an Activity or Fragment) guarantees it runs before any ad view is attached.
 */
class FreeVpnApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        MobileAds.initialize(this)
    }
}