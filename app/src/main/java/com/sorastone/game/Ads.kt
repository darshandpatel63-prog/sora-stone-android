package com.sorastone.game

import android.app.Activity
import android.content.Context
import android.view.MotionEvent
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
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAd
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAdLoadCallback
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

    /** Like [showRewarded] with the rewarded interstitial unit. Show an intro with a skip button first. */
    fun showRewardedInterstitial(onDone: (earned: Boolean) -> Unit) = showRewarded(onDone)

    /** True when the Native Ad for slot 0 or 1 is loaded. */
    fun isNativeReady(slot: Int): Boolean = false

    /** Size of the native ad view, so the Canvas UI can place it on a board and keep clear of it. */
    fun nativeDockHeightPx(): Int = 0

    fun nativeDockWidthPx(): Int = 0

    /**
     * Shows the Native Ad of [slot] at ([leftPx], [topPx]); it may follow a board. While [clickable]
     * is false (the player is moving) every touch passes through to the game. Safe to call every frame.
     */
    fun showNativeDock(slot: Int, leftPx: Int, topPx: Int, clickable: Boolean) {}

    fun hideNativeDock() {}

    /** Starts loading the Native Ad of [slot] if needed, without showing it. */
    fun preloadNative(slot: Int) {}

    val privacyOptionsRequired: Boolean
    fun showPrivacyOptions()
}

private const val LOAD_TIMEOUT_MS = 10_000L
private const val NATIVE_RETRY_MS = 60_000L
private const val DOCK_MEDIA_DP = 128 // Google requires at least 120 x 120 dp for video
private const val DOCK_HEIGHT_DP = 164
private const val DOCK_WIDTH_DP = 300
private const val AD_EXPIRY_MS = 55L * 60L * 1000L // full-screen ads expire after about an hour

/**
 * Google AdMob with UMP consent.
 * Debug builds use Google's test IDs. Release builds get the real IDs from GitHub secrets
 * at build time (see app/build.gradle.kts and the "Android Build" workflow).
 */
/** Holds one native ad view; while not [takesClicks] touches fall through to the game below. */
private class DockBox(context: Context) : FrameLayout(context) {
    var takesClicks = false

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean = takesClicks && super.dispatchTouchEvent(ev)
}

class AdManager(private val activity: Activity, private val root: FrameLayout) : AdHost {
    private val handler = Handler(Looper.getMainLooper())
    private val consent: ConsentInformation = UserMessagingPlatform.getConsentInformation(activity)
    private var initStarted = false
    private var ready = false
    private var resumed = true
    private var destroyed = false

    private var banner: AdView? = null
    private var bannerFailed = false

    private val nativeAds = arrayOfNulls<NativeAd>(2)
    private val nativeLoading = booleanArrayOf(false, false)
    private val nativeLoadedAt = longArrayOf(0L, 0L)
    private val nativeFailedAt = longArrayOf(-NATIVE_RETRY_MS, -NATIVE_RETRY_MS)
    private val dockViews = arrayOfNulls<DockBox>(2)
    private var dockKey = "" // last request, so the per-frame call is cheap

    private var bonus: RewardedInterstitialAd? = null
    private var bonusLoading = false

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
                loadNative(0)
                loadNative(1)
                loadBonus()
            }
        }.start()
    }

    // ---------------------------------------------------------------- native ads (on the boards, 2 slots)
    override fun isNativeReady(slot: Int): Boolean = nativeAds[slot.coerceIn(0, 1)] != null

    override fun nativeDockHeightPx(): Int = dp(DOCK_HEIGHT_DP)

    override fun nativeDockWidthPx(): Int =
        dp(DOCK_WIDTH_DP).coerceAtMost(activity.resources.displayMetrics.widthPixels - dp(20))

    private fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()

    private fun loadNative(slot: Int) {
        val id = BuildConfig.ADMOB_NATIVE_ID
        if (!ready || destroyed || nativeLoading[slot] || id.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (now - nativeFailedAt[slot] < NATIVE_RETRY_MS) return
        if (nativeAds[slot] != null && now - nativeLoadedAt[slot] < AD_EXPIRY_MS) return
        nativeLoading[slot] = true
        try {
            AdLoader.Builder(activity, id)
                .forNativeAd { ad ->
                    nativeLoading[slot] = false
                    if (destroyed) {
                        ad.destroy()
                        return@forNativeAd
                    }
                    removeDock(slot)
                    nativeAds[slot]?.destroy()
                    nativeAds[slot] = ad
                    nativeLoadedAt[slot] = SystemClock.elapsedRealtime()
                    dockKey = ""
                }
                .withAdListener(object : AdListener() {
                    override fun onAdFailedToLoad(error: LoadAdError) {
                        nativeLoading[slot] = false
                        nativeFailedAt[slot] = SystemClock.elapsedRealtime()
                    }
                })
                .withNativeAdOptions(NativeAdOptions.Builder().setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT).build())
                .build()
                .loadAd(AdRequest.Builder().build())
        } catch (_: Exception) {
            nativeLoading[slot] = false
            nativeFailedAt[slot] = now
        }
    }

    /** Media on the left; "Ad" badge, headline, text and button on the right. */
    private fun buildDockView(ad: NativeAd): NativeAdView {
        val view = NativeAdView(activity)
        view.setBackgroundColor(Color.parseColor("#F50D152C"))
        view.setPadding(dp(8), dp(18), dp(8), dp(18)) // top padding keeps AdChoices clear
        val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val media = MediaView(activity)
        row.addView(media, LinearLayout.LayoutParams(dp(DOCK_MEDIA_DP), dp(DOCK_MEDIA_DP)))
        val col = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, 0, 0)
        }
        fun text(value: String, size: Float, color: Int, lines: Int) = TextView(activity).apply {
            text = value
            textSize = size
            setTextColor(color)
            maxLines = lines
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val badge = text("Ad", 11f, Color.parseColor("#1A1200"), 1).apply {
            setBackgroundColor(Color.parseColor("#FFCA4B"))
            setPadding(dp(5), 0, dp(5), 0)
            minWidth = dp(22)
            minHeight = dp(16)
        }
        col.addView(badge, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val head = text(ad.headline ?: "", 13f, Color.WHITE, 2)
        col.addView(head)
        val body = text(ad.body ?: "", 11f, Color.parseColor("#B8C4E0"), 2)
        col.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val cta = Button(activity).apply {
            text = ad.callToAction ?: ""
            textSize = 12f
            setAllCaps(false)
            setBackgroundColor(Color.parseColor("#FFCA4B"))
            setTextColor(Color.parseColor("#1A1200"))
            minHeight = 0
            minimumHeight = 0
            setPadding(dp(4), 0, dp(4), 0)
            visibility = if (ad.callToAction.isNullOrEmpty()) View.GONE else View.VISIBLE
        }
        col.addView(cta, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32)))
        row.addView(col, LinearLayout.LayoutParams(0, dp(DOCK_MEDIA_DP), 1f))
        view.addView(row)
        view.mediaView = media
        view.headlineView = head
        view.bodyView = body
        view.callToActionView = cta
        view.setNativeAd(ad)
        return view
    }

    override fun showNativeDock(slot: Int, leftPx: Int, topPx: Int, clickable: Boolean) {
        val idx = slot.coerceIn(0, 1)
        // loadNative does nothing unless the ad is missing or older than an hour
        val stale = nativeAds[idx] == null || SystemClock.elapsedRealtime() - nativeLoadedAt[idx] >= AD_EXPIRY_MS
        if (stale && !nativeLoading[idx]) handler.post { loadNative(idx) }
        val key = "$idx,$leftPx,$topPx,$clickable,${nativeAds[idx] != null}"
        if (key == dockKey) return
        dockKey = key
        handler.post {
            if (destroyed || dockKey != key) return@post // hidden or moved meanwhile
            dockViews[1 - idx]?.visibility = View.GONE
            val ad = nativeAds[idx] ?: return@post
            val box = dockViews[idx] ?: DockBox(activity).also {
                it.addView(buildDockView(ad))
                val lp = FrameLayout.LayoutParams(nativeDockWidthPx(), dp(DOCK_HEIGHT_DP))
                lp.gravity = Gravity.TOP or Gravity.LEFT
                root.addView(it, lp)
                dockViews[idx] = it
            }
            // translation moves the view without a new layout pass on every frame
            box.translationX = leftPx.toFloat()
            box.translationY = topPx.toFloat()
            box.takesClicks = clickable
            box.visibility = View.VISIBLE
        }
    }

    override fun preloadNative(slot: Int) {
        val idx = slot.coerceIn(0, 1)
        if (nativeAds[idx] == null && !nativeLoading[idx]) handler.post { loadNative(idx) }
    }

    override fun hideNativeDock() {
        // dockKey is also cleared when a new ad arrives, so check the views themselves too
        if (dockKey.isEmpty() && dockViews.none { it?.visibility == View.VISIBLE }) return
        dockKey = ""
        handler.post { dockViews.forEach { it?.visibility = View.GONE } }
    }

    private fun removeDock(slot: Int) {
        dockViews[slot]?.let { root.removeView(it) }
        dockViews[slot] = null
    }

    // ---------------------------------------------------------------- rewarded interstitial
    private fun loadBonus() {
        val id = BuildConfig.ADMOB_REWARDED_INTERSTITIAL_ID
        if (!ready || destroyed || bonusLoading || bonus != null || id.isEmpty()) return
        bonusLoading = true
        RewardedInterstitialAd.load(
            activity, id, AdRequest.Builder().build(),
            object : RewardedInterstitialAdLoadCallback() {
                override fun onAdLoaded(ad: RewardedInterstitialAd) {
                    bonusLoading = false
                    bonus = ad
                }

                override fun onAdFailedToLoad(error: LoadAdError) {
                    bonusLoading = false
                }
            }
        )
    }

    /** Uses the rewarded interstitial if one is ready, otherwise an ordinary rewarded ad. */
    override fun showRewardedInterstitial(onDone: (earned: Boolean) -> Unit) {
        val ad = bonus
        if (ad == null || !resumed || showingFullScreen) {
            loadBonus()
            showRewarded(onDone)
            return
        }
        bonus = null
        rewardCb = onDone
        showingFullScreen = true
        var earned = false
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() {
                showingFullScreen = false
                finishReward(earned)
                loadBonus()
            }

            override fun onAdFailedToShowFullScreenContent(error: AdError) {
                showingFullScreen = false
                finishReward(false)
                loadBonus()
            }
        }
        ad.show(activity) { earned = true }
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
        for (i in 0..1) {
            removeDock(i)
            nativeAds[i]?.destroy()
            nativeAds[i] = null
        }
        bonus = null
        banner?.destroy()
        banner = null
    }
}
