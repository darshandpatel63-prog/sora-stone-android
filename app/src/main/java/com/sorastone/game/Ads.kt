package com.sorastone.game

/**
 * Ad integration point.
 *
 * This build ships a SIMULATED rewarded-ad flow (see Overlays.kt: a 5 second countdown, reward
 * only after completion, nothing on early close). That keeps the APK free of trackers and of
 * any ad-network account requirement while you develop.
 *
 * To go live with Google AdMob later:
 *  1. add `implementation("com.google.android.gms:play-services-ads:23.x")` to app/build.gradle.kts
 *  2. add your AdMob App ID meta-data to AndroidManifest.xml
 *  3. implement [AdProvider] below, load a RewardedAd, and call `onResult(true)` ONLY from
 *     OnUserEarnedRewardListener; then call `view.cmd("reward_complete", args("purpose" to p))`.
 *  4. use Google's TEST unit IDs until the store listing is approved.
 */
interface AdProvider {
    fun showRewarded(purpose: String, onResult: (verified: Boolean) -> Unit)
}

object AdConfig {
    const val SIMULATED = true
    // Official Google *test* unit IDs – safe for development.
    const val TEST_REWARDED = "ca-app-pub-3940256099942544/5224354917"
    const val TEST_INTERSTITIAL = "ca-app-pub-3940256099942544/1033173712"
}
