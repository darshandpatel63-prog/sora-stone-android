# Sora Stone – Android (Rust + Kotlin + Dart + Shell)

Web game (`adpuzzle-planner`) નું native Android version. APK **GitHub Actions** (`.github/workflows/android.yml`) માં બને છે – PC ની જરૂર નથી.

## ભાષા મુજબ વિભાગ

| ભાષા | ફોલ્ડર | કામ |
|---|---|---|
| 🦀 Rust | `core/` | આખું game logic: board, pieces, scoring, skills, hints, Daily puzzle (web જેવું જ), coins/diamonds, missions, login, ad-ladder, village, save/load |
| 🟣 Kotlin | `app/` | Android UI (Canvas), touch/drag, sound, haptics, JNI bridge |
| 🎯 Dart | `tools/` | `gen_icon.dart` (app icon PNG), `validate_catalog.dart` (data check) |
| 🐚 Shell | `scripts/` | Rust build (cargo-ndk), tests, icon, catalog export |

## APK કેવી રીતે બનાવવો (mobile થી)
1. GitHub પર નવી repo બનાવો, આ ZIP ની બધી files (ફોલ્ડર સહિત, `.github` પણ) upload કરો.
2. **Actions** tab → *Build Android APK* → ચાલવા દો (પહેલી વાર ~10–15 મિનિટ).
3. Run પૂરો થાય એટલે નીચે **Artifacts → SoraStone-APK** download કરો → phone માં install.
4. Tag `v1.0.0` push કરશો તો APK GitHub Release માં આપમેળે જોડાશે.

Play Store માટે signed release: repo Secrets માં `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD` મૂકો. Keystore ક્યારેય repo માં commit ન કરો.

## Web ➜ Native mapping
- `engine.ts`, `pieces.ts` → `core/src/engine.rs`, `pieces.rs`, `rng.rs` (Mulberry32 + date seed બિલકુલ સમાન → Daily Calm puzzle web જેવો જ)
- `profileMigration.ts`, `catalog.ts` → `profile.rs`, `catalog.rs` + `data/catalog.json`
- `App.tsx` state machine → `session.rs` (એક JSON command API)
- React/Canvas UI → `GameView.kt` + `Screens*.kt` + `Overlays.kt`
- WebAudio → `Sfx.kt` (procedural, કોઈ audio file નહીં)

`core/tests/parity.rs` માં web (TypeScript) engine ના આઉટપુટ સાથે સરખામણી કરતા tests છે (RNG, daily board, trays, hint, scoring, week keys).

## શું શામેલ છે
Zen + Daily Calm, 9×9 board, drag&drop, combos/perfect clear, Undo/Hint/Refresh, Bomb/Lightning/Prism/Hammer, Second Breath revive, 11 themes, 6 board frames, 8 block palettes (coins/diamonds/trial), Daily/Weekly/Monthly missions, milestone ladders, 7-day login, diamond ad-ladder, Sora Village (9 buildings, treasury), settings, offline save.

## હજી શામેલ નથી (તમારી મંજૂરી પછી)
Interactive plot-based town map, materials/stickers/effect packs/live skins/sound packs/presets, voice callouts, Blueprint/business-plan screen, real AdMob SDK.

## Security / Privacy
- App ને **કોઈ permission નથી**, internet નથી, tracking નથી. ડેટા ફક્ત phone માં (`allowBackup=false`).
- Ads **simulated** છે (5 સેકન્ડ countdown, early close = reward નહીં). Real AdMob માટે `Ads.kt` માં steps લખ્યા છે; ત્યારે privacy policy + consent (UMP) જરૂરી.
- Wallet/progress local છે, એટલે rooted phone પર edit થઈ શકે – online/PvP કે real-money ફીચર ઉમેરતા પહેલાં server-side validation જરૂરી.
- Release signing key સુરક્ષિત રાખો; GitHub Secrets જ વાપરો.

## Local commands (Termux/Linux)
```
./scripts/check_all.sh      # Rust tests + Dart catalog check
./scripts/build_rust.sh     # .so files (Android NDK જોઈએ)
```
