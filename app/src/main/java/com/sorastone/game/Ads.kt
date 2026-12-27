package com.sorastone.game

import android.app.Activity
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.nativead.MediaView
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.nativead.NativeAdView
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

    /** Returns true when a video-capable Native Ad is ready to display. */
    fun isNativeReady(): Boolean = false

    /** Shows or hides the 16:9 Native/Video Ad overlay centered inside the active ad modal. */
    fun showNativeAd(visible: Boolean) {}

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

    private var nativeAd: NativeAd? = null
    private var nativeLoading = false
    private var nativeOverlay: NativeAdView? = null
    private var nativeWanted = false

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
                loadNative()
            }
        }.start()
    }

    // ---------------------------------------------------------------- native / video ad
    override fun isNativeReady(): Boolean = nativeAd != null

    private fun loadNative() {
        val id = BuildConfig.ADMOB_NATIVE_ID
        if (!ready || destroyed || nativeLoading || nativeAd != null || id.isEmpty()) return
        nativeLoading = true
        try {
            val loader = AdLoader.Builder(activity, id)
                .forNativeAd { ad ->
                    nativeLoading = false
                    if (destroyed) { ad.destroy(); return@forNativeAd }
                    nativeAd?.destroy()
                    nativeAd = ad
                    if (nativeWanted) renderNativeOverlay()
                }
                .withAdListener(object : AdListener() {
                    override fun onAdFailedToLoad(error: LoadAdError) { nativeLoading = false }
                })
                .withNativeAdOptions(NativeAdOptions.Builder().setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT).build())
                .build()
            loader.loadAd(AdRequest.Builder().build())
        } catch (_: Exception) {
            nativeLoading = false
        }
    }

    override fun showNativeAd(visible: Boolean) {
        handler.post {
            nativeWanted = visible
            if (!visible) {
                nativeOverlay?.let { root.removeView(it) }
                nativeOverlay = null
                return@post
            }
            if (nativeAd != null) renderNativeOverlay() else loadNative()
        }
    }

    private fun renderNativeOverlay() {
        val ad = nativeAd ?: return
        nativeOverlay?.let { root.removeView(it) }
        val d = activity.resources.displayMetrics.density
        val pad = (12 * d).toInt()
        val widthPx = (activity.resources.displayMetrics.widthPixels - 64 * d).toInt().coerceAtLeast((220 * d).toInt())
        val mediaH = (widthPx * 9f / 16f).toInt().coerceAtMost((230 * d).toInt())

        val adView = NativeAdView(activity).apply {
            setBackgroundColor(Color.parseColor("#0D152C"))
            setPadding(pad, pad, pad, pad)
        }
        val box = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val media = MediaView(activity)
        box.addView(media, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, mediaH))
        val head = TextView(activity).apply {
            text = ad.headline ?: "Sponsored"
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(0, (6 * d).toInt(), 0, (2 * d).toInt())
        }
        box.addView(head)
        val cta = Button(activity).apply {
            text = ad.callToAction ?: "Learn More"
            setBackgroundColor(Color.parseColor("#FFCA4B"))
            setTextColor(Color.parseColor("#1A1200"))
            visibility = if (ad.callToAction.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        box.addView(cta, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        adView.addView(box)
        adView.mediaView = media
        adView.headlineView = head
        adView.callToActionView = cta
        adView.setNativeAd(ad)

        val lp = FrameLayout.LayoutParams(widthPx, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.TOP
            topMargin = (activity.resources.displayMetrics.heightPixels * 0.24f).toInt()
        }
        root.addView(adView, lp)
        nativeOverlay = adView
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
        nativeOverlay?.let { root.removeView(it) }
        nativeOverlay = null
        nativeAd?.destroy()
        nativeAd = null
        banner?.destroy()
        banner = null
    }
}
