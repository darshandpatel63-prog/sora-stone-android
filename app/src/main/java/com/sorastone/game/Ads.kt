package com.sorastone.game

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform

/** What the Canvas UI needs from the ad layer. */
interface AdHost {
    /** Space the bottom banner needs, including a small gap so game taps do not hit the ad. */
    fun bannerHeightPx(): Int

    /** Loads if needed and shows a rewarded ad. [onDone] gets true only when Google reports the reward as earned. */
    fun showRewarded(onDone: (earned: Boolean) -> Unit)

    /** Stops waiting for a rewarded ad; its callback will not be called. */
    fun cancelRewarded()

    /** Shows an interstitial if one is ready; otherwise this break is skipped. */
    fun showInterstitial()

    val privacyOptionsRequired: Boolean
    fun showPrivacyOptions()
}

private const val LOAD_TIMEOUT_MS = 10_000L
private const val AD_EXPIRY_MS = 55L * 60L * 1000L // full-screen ads expire after about an hour

/**
 * Google AdMob with UMP consent.
 * Debug builds use Google's test IDs. Release builds get the real IDs from GitHub secrets
 * at build time (see app/build.gradle.kts and the "Android Build" workflow).
 */
class AdManager(private val activity: Activity, private val root: FrameLayout) : AdHost {
    private val handler = Handler(Looper.getMainLooper())
    private val consent: ConsentInformation = UserMessagingPlatform.getConsentInformation(activity)
    private var initStarted = false
    private var ready = false
    private var resumed = true
    private var destroyed = false

    private var banner: AdView? = null
    private var bannerFailed = false

    private var interstitial: InterstitialAd? = null
    private var interstitialAt = 0L
    private var interstitialLoading = false

    private var rewarded: RewardedAd? = null
    private var rewardedAt = 0L
    private var rewardedLoading = false
    private var rewardCb: ((Boolean) -> Unit)? = null
    private val rewardTimeout = Runnable { finishReward(false) }

    /** True while a full-screen ad covers the game. */
    var showingFullScreen = false
        private set

    fun start() {
        val params = ConsentRequestParameters.Builder().build()
        consent.requestConsentInfoUpdate(
            activity,
            params,
            { UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { initIfAllowed() } },
            { initIfAllowed() }
        )
        initIfAllowed() // consent saved from an earlier launch
    }

    private fun initIfAllowed() {
        if (destroyed || initStarted || !consent.canRequestAds()) return
        initStarted = true
        MobileAds.setRequestConfiguration(
            RequestConfiguration.Builder()
                .setMaxAdContentRating(RequestConfiguration.MAX_AD_CONTENT_RATING_PG)
                .build()
        )
        val app = activity.applicationContext
        Thread {
            MobileAds.initialize(app) {}
            handler.post {
                if (destroyed) return@post
                ready = true
                addBanner()
                loadInterstitial()
                loadRewarded()
            }
        }.start()
    }

    // ---------------------------------------------------------------- banner
    override fun bannerHeightPx(): Int =
        AdSize.BANNER.getHeightInPixels(activity) + (8f * activity.resources.displayMetrics.density).toInt()

    private fun addBanner() {
        val v = AdView(activity)
        v.adUnitId = BuildConfig.ADMOB_BANNER_ID
        v.setAdSize(AdSize.BANNER)
        v.adListener = object : AdListener() {
            override fun onAdLoaded() { bannerFailed = false }
            override fun onAdFailedToLoad(error: LoadAdError) { bannerFailed = true }
        }
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        root.addView(v, lp)
        banner = v
        v.loadAd(AdRequest.Builder().build())
    }

    // ---------------------------------------------------------------- interstitial
    private fun loadInterstitial() {
        if (!ready || destroyed || interstitialLoading || interstitial != null) return
        interstitialLoading = true
        InterstitialAd.load(
            activity, BuildConfig.ADMOB_INTERSTITIAL_ID, AdRequest.Builder().build(),
            object : InterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: InterstitialAd) {
                    interstitialLoading = false
                    interstitial = ad
                    interstitialAt = SystemClock.elapsedRealtime()
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    interstitialLoading = false
                }
            }
        )
    }

    override fun showInterstitial() {
        if (SystemClock.elapsedRealtime() - interstitialAt > AD_EXPIRY_MS) interstitial = null
        val ad = interstitial
        if (ad == null || !resumed || showingFullScreen) {
            loadInterstitial()
            return
        }
        interstitial = null
        showingFullScreen = true
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                showingFullScreen = false
                loadInterstitial()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                showingFullScreen = false
                loadInterstitial()
            }
        }
        ad.show(activity)
    }

    // ---------------------------------------------------------------- rewarded
    private fun loadRewarded() {
        if (!ready || destroyed || rewardedLoading || rewarded != null) return
        rewardedLoading = true
        RewardedAd.load(
            activity, BuildConfig.ADMOB_REWARDED_ID, AdRequest.Builder().build(),
            object : RewardedAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedAd) {
                    rewardedLoading = false
                    rewarded = ad
                    rewardedAt = SystemClock.elapsedRealtime()
                    if (rewardCb != null) presentRewarded()
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    rewardedLoading = false
                    finishReward(false)
                }
            }
        )
    }

    override fun showRewarded(onDone: (earned: Boolean) -> Unit) {
        rewardCb = onDone
        if (SystemClock.elapsedRealtime() - rewardedAt > AD_EXPIRY_MS) rewarded = null
        when {
            !ready -> { initIfAllowed(); finishReward(false) }
            rewarded != null -> presentRewarded()
            else -> {
                handler.removeCallbacks(rewardTimeout)
                handler.postDelayed(rewardTimeout, LOAD_TIMEOUT_MS)
                loadRewarded()
            }
        }
    }

    override fun cancelRewarded() {
        handler.removeCallbacks(rewardTimeout)
        rewardCb = null
    }

    private fun presentRewarded() {
        val ad = rewarded ?: return
        if (!resumed || showingFullScreen) {
            finishReward(false)
            return
        }
        handler.removeCallbacks(rewardTimeout)
        rewarded = null
        showingFullScreen = true
        var earned = false
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                showingFullScreen = false
                finishReward(earned)
                loadRewarded()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                showingFullScreen = false
                finishReward(false)
                loadRewarded()
            }
        }
        ad.show(activity) { earned = true }
    }

    private fun finishReward(earned: Boolean) {
        handler.removeCallbacks(rewardTimeout)
        val cb = rewardCb ?: return
        rewardCb = null
        cb(earned)
    }

    // ---------------------------------------------------------------- consent
    override val privacyOptionsRequired: Boolean
        get() = consent.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED

    override fun showPrivacyOptions() {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) { initIfAllowed() }
    }

    // ---------------------------------------------------------------- lifecycle
    fun onPause() {
        resumed = false
        banner?.pause()
        if (!showingFullScreen) finishReward(false) // never pop an ad over a backgrounded game
    }

    fun onResume() {
        resumed = true
        banner?.resume()
        if (bannerFailed) {
            bannerFailed = false
            banner?.loadAd(AdRequest.Builder().build())
        }
    }

    fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        rewardCb = null
        banner?.destroy()
        banner = null
    }
}
