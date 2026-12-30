# Sora Stone — ગ્રહ, સિક્કા અને Ads સિસ્ટમ

> **AI / developer માટે:** નવી ગેમ ઉમેરતા પહેલા આ આખી ફાઇલ વાંચો. કોડ બદલો તો આ ફાઇલ પણ બદલો.
> જવાબ શુદ્ધ ગુજરાતીમાં આપવો. ads, coin દર કે save format માલિકને પૂછ્યા વગર ન બદલવા.

## 1. ગ્રહ સિસ્ટમ

| ફાઇલ | કામ |
|---|---|
| `SpaceCatalog.kt` | ગ્રહોની યાદી, કદ, કક્ષા, ઝડપ, એડ સ્ટેશન |
| `SpaceScene.kt` | 3D દેખાવ: જમીન, પાણી, સ્મારક (`landmarks`) |
| `SpaceMeshes.kt` | 3D આકાર |
| `ScreenSpace.kt` | ઉડાન, ગ્રહ પરનું HUD, touch |

(બધી `app/src/main/java/com/sorastone/game/` માં)

### નિયમો (આપમેળે ગણાય છે, હાથે ન લખવા)

| વસ્તુ | સૂત્ર |
|---|---|
| વજન | `storageMb * 10 + ramMb` |
| ગ્રહની ત્રિજ્યા | `1.2 + 0.22 * √વજન` (1.7 થી 4.8) |
| ક્રમ | હળવી ગેમ સૂર્યની નજીક, ભારે દૂર |
| કક્ષાનો સમય | સૌથી નજીક = 1 કલાક; `T = 3600 × (r / r₀)^1.5` સેકન્ડ |
| સ્થાન | ફોનની ઘડિયાળ પરથી, એટલે app બંધ કરો તો પણ ગ્રહ ફરતા રહે |
| એડ સ્ટેશન | દરેક 3 ગેમ ગ્રહ પછી 1 (`STATION_EVERY`) |

`storageMb` અને `ramMb` **અંદાજ** છે, app માં માપેલા નથી. નવી ગેમ માટે માપવા: Android Studio Profiler કે `adb shell dumpsys meminfo <package>`.

### દરેક ગ્રહ પર શું હોવું જ જોઈએ

| ગેમ ગ્રહ | એડ સ્ટેશન |
|---|---|
| 2 જાહેરાત બોર્ડ | 2 જાહેરાત બોર્ડ + અવકાશમાં screen |
| 2 રિવોર્ડ પિલર (🎁 ગેમ સિક્કા, 💎 હીરા) | 2 રિવોર્ડ પિલર |
| Play, Tools, Shop, Rules, How, Daily | Play બટન નથી, moon નથી |
| ગેમ મુજબ જમીન, પાણી, આકાશ | પટ્ટા ખેંચતા પક્ષી, જમીન પર રંગીન pad |

## 2. સિક્કા સિસ્ટમ

| ફાઇલ | કામ |
|---|---|
| `core/src/wallet.rs` | દર (`RATES`), ભાવ, ખરીદી, અદલાબદલી |
| `core/src/catalog.rs` | `REWARDED_COIN_PACK = 40`, coin ad cooldown 5 મિનિટ |
| `ScreenWallet.kt` | wallet icon, નામ, Coin Exchange સ્ક્રીન |

- 🪙 **Universal coin** (`main`) બધે ચાલે. ગેમના સિક્કા ઓછા પડે તો બાકીના universal માંથી કપાય.
- દર = 1 universal coin બરાબર કેટલા ગેમ સિક્કા.
- ગેમ શોપનો ભાવ = મૂળ ભાવ × દર. Ad ઇનામ = 40 × દર.
- 💎 બધે સરખા. Legendary વસ્તુ ફક્ત 💎 થી.

| wallet | aero | runner | gravity | bottle | table | combat |
|---|---|---|---|---|---|---|
| દર | 3 | 8 | 3 | 1 | 1 | 1 |

**દર નક્કી કરવાની રીત:** ગેમ એક run માં જેટલા વધુ સિક્કા આપે, તેટલો દર મોટો.

**Save format:** નવા field `#[serde(default)]` સાથે જ ઉમેરવા. જૂના field ન કાઢવા, ન નામ બદલવું.

## 3. Ads સિસ્ટમ

| પ્રકાર | ક્યાં | ક્યારે |
|---|---|---|
| Banner | નીચે, બધા page | હંમેશા |
| Interstitial | રમત વચ્ચેના વિરામમાં | 15 મિનિટનો નિયમ |
| Rewarded | રિવોર્ડ પિલર, revive, Exchange | user બટન દબાવે ત્યારે જ |
| Rewarded Interstitial | એડ સ્ટેશન પર ઉતરો ત્યારે | 6 સેકન્ડ intro + "ના" બટન, 15 મિનિટમાં 1 વાર |
| Native | ગ્રહના બોર્ડ અને સ્ટેશનના screen પર | બોર્ડ દેખાય ત્યાં સુધી ચાલુ (ઊભા કે ચાલતા); click ફક્ત 0.6 સેકન્ડ ઊભા રહ્યા પછી; એક સમયે 1 |

### ⚠️ માલિકનો નિર્ણય (2026-12-30)

Ad ઉપરની અલગ panel માં નહીં, **બોર્ડ/screen પર જ** અને ચાલતી વખતે પણ ચાલુ રાખવી. ફરતી ad માં AdMob નું જોખમ રહે છે, એટલે `spaceBoardAd` અને `DockBox` ના આ રક્ષણ કદી ન કાઢવા:

- ચાલતા, ઉડતા, ફેરવતા કે આંગળી સ્ક્રીન પર હોય ત્યારે ad click ન લે (touch ગેમમાં જાય).
- 0.6 સેકન્ડ ઊભા રહ્યા પછી જ click લાગે.
- કદ 300×164 dp સ્થિર; બટન અને joystick થી દૂર; નીચે કોઈ tap વાળી વસ્તુ draw ન થાય.
- click પછી શું ખૂલે તે AdMob SDK નક્કી કરે (Play Store/browser); તેમાં ફેરફાર ન કરવો.

### કદી ન કરવું (AdMob account બંધ થઈ શકે)

1. અસલી ad પક્ષી, જમીન કે ફરતી વસ્તુ પર ન મૂકવી. ત્યાં ફક્ત શણગાર.
2. Native ad Canvas/texture માં draw ન કરવી. હંમેશા `NativeAdView`.
3. "Ad" લેબલ અને AdChoices ઢાંકવા નહીં; media 120×120 dp થી નાનું નહીં.
4. Ad ની ઉપર કે અડીને game બટન ન મૂકવા.
5. Ad click કરવા માટે ઇનામ કે વિનંતી નહીં.
6. Rewarded ad user ની મરજી વગર શરૂ ન કરવી.

### IDs (GitHub Secrets → workflow → `BuildConfig`)

| Secret | `BuildConfig` | ફરજિયાત |
|---|---|---|
| `ADMOB_APP_ID` | manifest | હા |
| `ADMOB_BANNER_ID` | `ADMOB_BANNER_ID` | હા |
| `ADMOB_INTERSTITIAL_ID` | `ADMOB_INTERSTITIAL_ID` | હા |
| `ADMOB_REWARDED_ID` | `ADMOB_REWARDED_ID` | હા |
| `ADMOB_NATIVE_ADVANCED_ID` | `ADMOB_NATIVE_ID` | ના (ખાલી = બંધ) |
| `ADMOB_REWARDED_INTERSTITIAL_ID` | `ADMOB_REWARDED_INTERSTITIAL_ID` | ના |
| `ADMOB_APP_OPEN_ID` | હજુ વપરાતું નથી | ના |

Debug APK માં ફક્ત Google ના test ID વપરાય છે. **તમારી પોતાની live ad પર કદી click ન કરો.**

## 4. નવી ગેમ ઉમેરવાની checklist

1. **Rust:** `core/src/` માં engine અને test; `session/ext.rs` માં command અને view.
2. **સિક્કા:** `wallet.rs` ના `RATES` માં id અને દર; ઇનામ `add_coins("id", n)`, ખરીદી `pay("id", coins, diamonds)`.
3. **Reward ad:** નવું purpose હોય તો `request_ad` / `reward_complete` માં, અને `Overlays.kt` ના `adCopy` માં લખાણ.
4. **Wallet UI:** `ScreenWallet.kt` માં id, icon, નામ.
5. **ગેમ સ્ક્રીન:** `ScreenXxx.kt`; `GameView.kt` માં `ui`, draw, touch, Back.
6. **ગ્રહ:** `SpaceCatalog.kt` ની `games` યાદીમાં `GamePlanet(...)` ઉમેરો: `id`, નામ, રંગ, `storageMb`, `ramMb`, `waterColor`, આકાશ, જમીન, નિયમો. કદ, કક્ષા અને એડ સ્ટેશન આપમેળે ગોઠવાશે.
7. **Scenery:** `SpaceScene.buildPlanetTerrain` માં `"id" -> { ... }` (ન લખો તો સાદી default scenery).
8. **Launch/Shop:** `ScreenSpace.kt` ના `spaceLaunchFromPlanet`, `spaceOpenShop`, `planetStatLine`.
9. **Multiplayer:** ફક્ત Friends → Create room (`ScreenRoom.kt`, `RoomNet.kt`); અલગ Wi-Fi બટન નહીં.
10. **ચકાસણી:** `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, `cargo test --release`, પછી **Android Build** (debug) અને ફોન પર test.
