# Sora Stone – Android (Rust + Kotlin + Dart + Shell)

Web game (`adpuzzle-planner`) નું native Android version. APK **GitHub Actions** (`.github/workflows/android build.yml`) માં બને છે – PC ની જરૂર નથી.

## ભાષા મુજબ વિભાગ

| ભાષા | ફોલ્ડર | કામ |
|---|---|---|
| 🦀 Rust | `core/` | આખું game logic: board, pieces, scoring, skills, hints, Daily puzzle (web જેવું જ), coins/diamonds, missions, login, ad-ladder, 2048 game (`core/src/games/game_2048/`), save/load |
| 🟣 Kotlin | `app/` | Android UI (Canvas), touch/drag, sound, haptics, JNI bridge |
| 🎯 Dart | `tools/` | `gen_icon.dart` (app icon PNG), `validate_catalog.dart` (data check) |
| 🐚 Shell | `scripts/` | Rust build (cargo-ndk), tests, icon, catalog export |

## APK / AAB કેવી રીતે બનાવવા (mobile થી)

1. **Actions** → **Android Build** → **Run workflow**.
2. `build_type` પસંદ કરો અને `version_name` લખો (default `1.0.0`).

| build_type | શું બને | Ads |
|---|---|---|
| `debug` | APK | Google ની test IDs |
| `release` | APK + AAB (+ `.idsig`) | તમારી AdMob IDs |
| `both` | ઉપરનું બધું | બંને |

3. Run પૂરો થાય એટલે **Releases** માં draft release માંથી download કરો. Build નંબર = workflow run નંબર.

### Release માટે GitHub Secrets

`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`, `ADMOB_APP_ID`, `ADMOB_BANNER_ID`, `ADMOB_INTERSTITIAL_ID`, `ADMOB_REWARDED_ID`

- અસલી IDs કોઈ file માં લખવી નહીં. Release APK ની પોતાની ads પર ક્યારેય click ન કરવું (AdMob account બંધ થઈ શકે).
- Debug app અલગ id (`com.sorastone.game.debug`) થી install થાય છે.

## Web ➜ Native mapping
- `engine.ts`, `pieces.ts` → `core/src/engine.rs`, `pieces.rs`, `rng.rs` (Mulberry32 + date seed બિલકુલ સમાન → Daily Calm puzzle web જેવો જ)
- `profileMigration.ts`, `catalog.ts` → `profile.rs`, `catalog.rs` + `data/catalog.json`
- `App.tsx` state machine → `session.rs` (એક JSON command API)
- React/Canvas UI → `GameView.kt` + `Screens*.kt` + `Overlays.kt`
- WebAudio → `Sfx.kt` (procedural, કોઈ audio file નહીં)

`core/tests/parity.rs` માં web (TypeScript) engine ના આઉટપુટ સાથે સરખામણી કરતા tests છે (RNG, daily board, trays, hint, scoring, week keys).

## શું શામેલ છે
Zen + Daily Calm, 9×9 board, drag&drop, combos/perfect clear, Undo/Hint/Refresh, Bomb/Lightning/Prism/Hammer, Second Breath revive, 11 themes, 6 board frames, 8 block palettes (coins/diamonds/trial), Daily/Weekly/Monthly missions, milestone ladders, 7-day login, diamond ad-ladder, settings, offline save.

**🔢 2048 (નવી game):** 4×4, 2 (90%) / 4 (10%) spawn, merge-once rule, કોઈ 2048 cap નથી (4096, 8192… board ભરાય અને merge ન બચે ત્યાં સુધી), 2048 પર Continue/New, Undo (3 free પછી rewarded ad), Hint (2 free પછી ad), **1 life = 1 rewarded ad** (Game Over પછી, મહત્તમ 3 revive), 6 themes (Classic/Dark/Neon/Ocean/Forest/Mono) + preview, theme મુજબ sounds, merge effects, 2048 confetti, haptics/sound/reduced-motion toggles, અલગ save (`sora_stone_2048_v1`). Interstitial ફક્ત Game Over પછી New Game વખતે (≥2 rounds, ≥15 મિનિટ cooldown).

**🧩 Number Merge (ત્રીજી game):** 5×8 board, શરૂઆતમાં ફક્ત `1` (80%) અને `2` (20%). આંગળીથી સરખા આંકડાવાળા પાડોશી tiles (આડા/ઊભા/ત્રાંસા) trace કરો → છોડો → એક tile બને (sum). પછી gravity + refill. **A–F stage નથી**: મોટી values ફક્ત merge થી બને, અને suffix (K=1,000 · L=1,00,000 · M · Cr · B …) `core/data/number_merge_suffixes.json` માં data-driven (એક જ formatter). Combo ×N, Target + Max 👑, score, best, 6 themes, 3 tile colour sets (colour-blind સહિત), 6 stickers, 4 merge effects (Burst/Stars/Shockwave/Confetti), reduced-motion/sound/haptics, tools: Undo, Hint, Shuffle, Remove 🔨, Bomb 💣 (થોડા free, પછી rewarded ad). Game અધૂરી હોય ને બંધ કરો તો **ત્યાંથી જ** ચાલુ થાય (અલગ save `sora_stone_numbermerge_v1`); settings માં "Restart game" અને "Reset ALL progress" છે.
- **Interstitial (આ game):** દરેક વખતે *નવો સૌથી મોટો block ≥ 1000* બને ત્યારે 1 interstitial (merge animation પૂરી થયા પછી), અને દર **15 મિનિટે** (app-wide) એક; tracing દરમિયાન ક્યારેય નહીં. AdMob interstitial (ad તૈયાર ન હોય તો તે break છોડી દેવાય).

**📢 Bottom banner:** દરેક screen પર નીચે જગ્યા reserve (content ઉપર ક્યારેય overlap નહીં). AdMob 320×50 banner.

**💰 Economy (tight):** missions/ladders ના reward ખૂબ નાના અને ladders geometric (×1.7) વધે; run દીઠ diminishing returns; diamonds ખૂબ દુર્લભ; coin-ad 5 મિનિટ cooldown. જૂની inflated save આપમેળે migrate (coins ≤300, diamonds ≤10, best score સચવાય). Village **કાઢી નાખ્યું**.

## હજી શામેલ નથી (તમારી મંજૂરી પછી)
Interactive town map (village હવે નથી), materials/stickers/effect packs/live skins/sound packs/presets, voice callouts, Blueprint/business-plan screen.

## Security / Privacy
- App ની એક જ permission **INTERNET** છે (ફક્ત Wi-Fi rooms માટે). Tracking નથી. ડેટા ફક્ત phone માં (`allowBackup=false`).
- Ads હવે **Google AdMob SDK** થી આવે છે (UMP consent સાથે). Play Store પર મૂકતા પહેલા privacy policy અને Data safety form ભરવું જરૂરી.
- Wallet/progress local છે, એટલે rooted phone પર edit થઈ શકે – online/PvP કે real-money ફીચર ઉમેરતા પહેલાં server-side validation જરૂરી.
- Release signing key સુરક્ષિત રાખો; GitHub Secrets જ વાપરો.

## Local commands (Termux/Linux)
```
./scripts/check_all.sh      # Rust tests + Dart catalog check
./scripts/build_rust.sh     # .so files (Android NDK જોઈએ)
```

## ♟ Chess (નવું)
- **3 mode:** Bot (5 level, offline) · એક ફોનમાં બે ખેલાડી · Local Wi-Fi (બે ફોન). **Online mode ઇરાદાપૂર્વક ઉમેર્યો નથી.**
- FIDE નિયમો Rust (`core/src/games/chess`) માં: castling, en passant, promotion, check/checkmate/stalemate, 3-fold, 50/75-move, dead position, timeout, draw offer, resign. Perft tests પાસ.
- Time control: Unlimited, Bullet/Blitz/Rapid presets, Custom (1–60 મિનિટ + 0–30 સેકન્ડ increment).
- 6 board theme, 6 piece style (app માં જ દોરેલા vector), 10 avatar sticker, tap + drag, legal-move hints, move list, PGN share.
- Save: `sora_stone_chess_v1`. Ads: match દરમિયાન કોઈ ad નહીં; પૂર્ણ થયેલી game છોડતી વખતે જ interstitial (15 મિનિટ cooldown). Chess માં rewarded ad નથી.
- **Wi-Fi mode:** `INTERNET` permission જરૂરી (ફક્ત ફોન↔ફોન socket, કોઈ server નહીં). Host 7-અંકનો code બતાવે (IP નો છેલ્લો અંક + 4-અંક token). બે ફોન એક જ Wi-Fi/hotspot પર જોઈએ. Reconnect નથી; connection તૂટે તો "Claim win".

## Number Merge ફેરફાર
- ફક્ત **બેકી (even)** સંખ્યાઓ. નવા tools: **Swap (⇄)** અને **Swap 4 (✣)** — દરેકના 2 free, પછી rewarded ad અથવા 💎100 (1 use) / 💎200 (2 uses). આ 💎 વિકલ્પ 2048 ના Undo/Hint માં પણ છે.

## 👥 Friends rooms (Stage 1)
- Title → **Friends**: Create a room (game: Block / 2048 / Number Merge, 3/5/10/15 min) or Join with the 7-digit code. Local Wi-Fi/hotspot only.
- Host phone = hub (`RoomNet.kt`, port 48124, max ~150 sockets, 4-digit token, lock-out after 20 wrong codes). Each phone plays its own board; the host only collects scores and relays chat.
- Live strip on top of the game: timer + top-3 + my rank. Tap it → dashboard (game paused, room clock runs): **Score** rank, **Speed** rank (points per minute), **Chat** (all or selected people; memory only, no database).
- Results at the end (both rankings), host can play again. Interstitial only when leaving (15-minute global cooldown). Banner stays on every page.
- Revive inside rooms is paused until Stage 3 (needs friends' permission).
- Tools: `tools/` none; logic tests: `RoomLogic` (ranking) checked on the JVM; network code not yet tested on real phones.

## 👀 Spectators (Stage 2)
- Host option "Spectators: allowed / not allowed". Spectators join with the same code (choose **Spectator** on the join page), at any time, up to the room limit (~150 sockets). They never send moves.
- Spectators see a live read-only picture of any player's board (Block 9×9, 2048, Number Merge), switch with ◀ ▶ or the Players list, and can use the dashboard + chat.
- A player whose game is over gets "Watch the others live" (auto-spectate) and can switch between all remaining players the same way.
- Spectators get an interstitial on the shared 15-minute cadence (checked every 30 s); the banner stays on every page.
- Board pictures are sent ~1× per second (≤6 KB) and relayed only to the people watching that player.

## 🙏 Extra life in rooms (Stage 3)
- Game over → **Ask friends for a life**. Every other connected player gets Allow / Deny (their game pauses, the room clock runs). **First Allow wins**; all Deny or 20 s without an answer = no life. Max 2 extra lives per player per room game.
- If allowed: the player watches ONE rewarded ad (Block: Second Breath, 2048: revive, Number Merge: reshuffle that always leaves a playable board) and continues from where the game ended; score is kept and the time spent dead is not counted for the "points per minute" rank.
- If denied/no answer: no ad, no life; the player can watch the others. Rewarded-ad revives outside the permission flow are blocked inside rooms.

## ♟ Chess bracket (Stage 4)
- Room game "Chess bracket": single elimination. Host picks the clock (1+0 … 10+5), can **swap any two players** in the lobby to decide who plays whom (M1, M2 …), starts the bracket, then taps **Start next round** when it wants. All matches of a round run together; an odd player gets a bye.
- Moves go phone → host hub → opponent; each phone validates every move with its own Rust chess engine. Draws (or disagreeing results) are replayed with colours swapped; the 3rd draw is decided by a seeded coin. A player who disconnects forfeits to the opponent ("Claim win").
- Bracket screen shows all rounds live (✔ / ♟ live / ⏳), your status, **Watch** buttons for live matches (spectators and eliminated players), room chat, and the champion 🏆. Host can start a new bracket.
- Spectators of the room see boards of live matches (read-only, ~1 snapshot/0.6 s) with the same 15-minute interstitial cadence. No rewarded ads in chess.
- Pure bracket logic (`Bracket`) is unit-checked on the JVM; network flow is not yet tested on real phones.

## 💰 Bets (Stage 5)
- Host chooses a stake per player: **Free**, or 50/100/250/500 🪙 and 0/1/2/5/10 💎 (or both). Joiners see the stake **before** joining (room preview card) and need to own it; spectating is always free.
- The stake is locked (taken out of the wallet into escrow, Rust `room_stake_*`) when you enter the room. **Winner takes the pot** (stake × players): highest score in score games, champion in the chess bracket.
- Refund: leaving the lobby before the start, the host closing the room, or the host cancelling mid-game refunds the others. Leaving/disconnecting/closing the app after the start = stake lost. Playing again asks for a new stake.
- Economy safety: settling is capped by what was staked × max players and only works with an open escrow; the escrow is not saved, so it cannot be duplicated. Remaining risk: no server — a modified app can lie about the winner (documented; treat bets as friendly).

## 🐦 AeroFlock Arena (Stage A — solo)

- Rust: `core/src/games/aeroflock/` (catalog = data tables, `sim.rs` = 60 Hz deterministic flight + Coin Rush state machine, loadout validator, save `sora_stone_aeroflock_v1`). Commands `af_*`; fast per-frame JNI `nativeAeroStep`.
- Kotlin: `ScreenAero.kt` (menu, flying canvas, Loadout = Bird Skill Collection 3 slots + 1 Chirplet, results, revive/2× ads).
- Shop: Birds / Skins / Chirps tabs. Legendary items = 💎 only; higher tiers cost more 💎.
- Wallet reward is small: max 40 🪙 per run, 150 🪙 per day.
- Chess menu: the separate "Two phones · Wi-Fi" card was removed; Friends → Create room → Chess is the one way.
- Not yet: Wi-Fi multiplayer for AeroFlock (Stage B), sounds/voices per bird, transformations.

## 🐦 AeroFlock — Stage B (Wi-Fi rooms)

- Friends → Create room → **🐦 AeroFlock race** (host picks duration, spectators, bets like other games).
- Host sends one shared **seed** at start → every phone simulates the same obstacles (loadouts never change the layout). 1.5 s start protection.
- Others' birds are drawn **dimmed** at their real relative distance (edge markers when off-screen). Positions: players send ~5 Hz, host relays ONE batched message every 250 ms (max 60 entries) → no N×N flood.
- Live top-3 strip, dashboard, chat, spectators (mini view), results, bets: same room system as the other games.
- Crash = out for this match. "Ask friends for a life" → friends Allow → then rewarded ad → revive (1 per run). Room runs pay no wallet coins.
- Not yet tested on real phones / many players.

## 🐦 AeroFlock — Stage C (sound & looks)

- Synthesized sounds (no audio files): flap tick, per-bird call (pitch pattern differs per bird) on near-miss / Coin Rush, Coin Rush fanfare, world-change whoosh.
- World transformations (cosmetic): fish tail in Ocean, astronaut helmet + jet flame in Space, neon glow ring in Neon, leaf cap in Forest.
- FX: screen shake on crash / shield break, gold flash when Coin Rush begins.
- Fix: crash panel no longer freezes on "TAP TO FLY" (stale cached state was read as a revive).

## 🐦 AeroFlock — Stage D (modes & tournaments)

Host picks in Friends → Create room → AeroFlock race:
- **Score race** · **Distance race** · **Coin race** · **Friend survival** (longest alive) · **Team A vs B** (teams by join order: even/odd id; team total = sum of members' scores).
- **Rounds 1 / 3 / 5**: more than 1 = Wi-Fi tournament. Placement points per round (10,7,5,3,2,1), cumulative table in results, champion after the last round. Revives are OFF in tournaments (host denies "Ask friends for a life").
- Hub ranks by one reported number; each phone reports the metric of the chosen mode. Bets still pay the top individual of the final round.
- Not tested on real phones; tournament logic lives in RoomHub (sockets) and has no automated test.

## 🎲 નવી 6 games + missions + room ફિક્સ (v1.1)

| Game | Rust | Kotlin | Room (Friends → Create room) |
|---|---|---|---|
| Ludo / ISTO / Snakes & Ladders / Color Cards | `core/src/games/table/` (`Engine` trait, host authoritative) | `ScreenTable*.kt` | Host ફોન રેફરી; ખેલાડીઓ `tact` મોકલે, `tview` મળે; spectator ને public view |
| Bottle Flip | `core/src/games/bottle/` | `ScreenBottle.kt` | સરખા seed પર score race (`ranked`) |
| Gravity Flip | `core/src/games/gravity/` | `ScreenGravity.kt` | સરખા seed પર score race (`ranked`) |

- Commands: `tb_*` (table), `bf_*` (bottle), `gf_*` (gravity), `gm_claim`, `x_catalog` → `core/src/session/ext.rs`. JNI: `nativeLoadX/nativeSaveX/nativeSim`.
- Saves (નવા namespace): `sora_stone_x_v1` (keys `table`, `bottle`, `gravity`). જૂના save બદલાયા નથી; `Profile.gm` serde default.
- Missions: `core/src/gmissions.rs` — દરેક game ના 6 missions (3 daily · 2 weekly · 1 monthly) + "Collect all". UI: Missions → 🎮 Games. Daily Calm ની જગ્યાએ **Daily Challenges** picker (દરેક game નો પોતાનો daily, +12 🪙).
- Economy: table games AI સામે જીત 4/8/12 🪙 (level 1/2/3), હાર 1 🪙, દૈનિક cap 100; Bottle 20/run, 100/day; Gravity 30/run, 120/day. Rooms માં coins નહીં (ફક્ત bet). Legendary = ફક્ત 💎.
- Room fix: peek-client ની stale "lost" event હવે અવગણાય છે (`RoomClient` identity + peek પછી internal close), roster `ep` (epoch) થી જૂનો roster start પછી lobby માં પાછો નથી ધકેલતો. Spectator: Friends → 👀 Watch a room, "Room already started" પર "Watch instead".
- Performance: `Sfx` હવે અલગ HandlerThread પર (AeroFlock touch lag), `Game.call` ની save debounce (800 ms) + `onPause` માં save.
- ISTO: Ashta-Chamma જેવો profile; અસલ ગુજરાતી ISTO નિયમો user પાસે confirm કરવાના બાકી (`custom` mode માં toggles).

## 🏃 Sora Runner 3D (v1.2)

કોડથી જ બનેલો 3D endless runner (OpenGL ES 2.0; કોઈ image/model/audio ફાઇલ નથી, કોઈ નવી library નથી).

| વિભાગ | વિગત |
|---|---|
| Hero | માનવ અને વાનર |
| પીછો કરનાર | શિકારી, ચુડેલ |
| Biomes | જંગલ, રસ્તો, રણ, બરફ, નદી, ચંદ્ર |
| ખાસ | ડાબે/જમણે વળાંક, ડાળી પર લટકીને/ઝૂલીને ખીણ પાર કરવી |
| Power-ups | Magnet, Shield, Board, Double |
| Modes | Endless, Daily, Time (90 સેકન્ડ), Move Lab |
| Multiplayer | ફક્ત Friends → Create room (score race + ghost) |

### કોડ ક્યાં છે
| ભાગ | ફાઇલ |
|---|---|
| Rules, economy, save | `core/src/games/runner/` |
| Commands (`rn_*`) | `core/src/session/ext.rs` |
| 3D mesh, shaders | `R3Mesh.kt` |
| Scene | `R3Scene.kt` |
| GL surface | `R3Gl.kt` |
| Menu, HUD, input | `ScreenRunner.kt` |

### Economy અને ads
- Run દીઠ વધુમાં વધુ 40 🪙, દિવસમાં 150 🪙.
- `h_surya` (25 💎) અને `v_suvarna` (40 💎) skins ફક્ત diamonds થી.
- Run દીઠ 1 revive (rewarded ad). Revive વાળો run rank માં ગણાતો નથી.
- Interstitial 15 મિનિટના નિયમે. Ads AdMob SDK થી (debug = test IDs, release = GitHub secrets).

### મર્યાદા
- Room score દરેક ફોન પોતે મોકલે છે, host ચકાસતો નથી. તેથી **cheating શક્ય છે**; મોટી bet ન રાખવી.
- Save `sora_stone_x_v1` માં નવી key `runner`; જૂના save બદલાયા નથી.
- Real phone પર FPS, swipe feel અને 3D/Canvas layering હજી test થયા નથી.

## 🏃 Sora Runner 3D (v1.3)

| ઉમેરો | વિગત |
|---|---|
| લાંબી દુનિયા | એક map લગભગ એક મિનિટ (640–780 m), પછી રસ્તાની પસંદગી |
| Tutorial | પહેલી વાર welcome card અને 8 પાઠ; swipe ન થાય ત્યાં સુધી રમત થોભે (ગુજરાતી/English) |
| પ્રથમ વખત સૂચના | નવી દુનિયા, power-up અને પીછા વખતે ટૂંકી સમજ |
| Hero | smooth અને વધુ માણસ જેવો આકાર: ચહેરો, વાળ, હાથ, ઘૂંટણ |
| નવી દુનિયા | પર્વત, દરિયો, અવકાશ મથક, પાણી નીચે (કુલ 10) |
| નવી ચાલ | Vault, Glide, Zipline; ચંદ્ર/અવકાશમાં rover |
| Gear અને pets | `t_gloves`, `t_boots`, `t_wings` (💎); 3 pets |
| Mode | Sprint 1000 m; Room માં score, distance, sprint, survival, team |

- Lessons: `sim.rs` (`build_tutorial`, `wait`), લખાણ `ScreenRunner.kt` (`RN_LESSONS`).
- Room host અશક્ય score નકારે છે (`RoomLogic.runnerPlausible`); માની શકાય તેવો ખોટો score હજી પકડાતો નથી.
- હજી બાકી: chase/tag, relay, spectator 3D camera, wall-run, tilt control.

## ⚔ Combat Arena (નવું)
Code થી જ બનેલી 2D action game: Team Deathmatch, Free For All, Battle Royale (offline, bots) અને Training.
Plan અને કેટલું બન્યું છે તે: `docs/COMBAT_ARENA_SPEC.md`. મિત્રો સાથે: Friends → Create room → Combat Arena (2–8 ખેલાડી, એક જ Wi-Fi કે hotspot). ફોન પર test બાકી છે.

- **Spectator:** room code વડે Friends → Watch a room. વધુમાં વધુ 4 જણ; ◀ ▶ થી ખેલાડી બદલો.
- **Replay:** result screen પર "Replay last moments" (છેલ્લા 8 સેકન્ડ, ફક્ત memory માં).
- બટન ગમે ત્યાં ખસેડો (Style → Move buttons), 4 attachments, room માં arena vote

- લાલ FIRE બટન (પકડો = auto-aim, ખેંચો = જાતે નિશાન), respawn countdown, લાલ/વાદળી/સફેદ બોર્ડર
- 10 map (lift અને ચાલતા platform સાથે), Battle Royale માં Solo/Duo/Squad અને revive

## 🎲 Board games (Tier 1)

બધી games એક જ table engine પર છે: નિયમો Rust માં, host ફોન રેફરી.

| Game | Rust (`core/src/games/table/`) | ખેલાડી | Modes અને limits |
|---|---|---|---|
| ⭕ Five in a Row | `gomoku.rs` | 2 | Free, Renju-lite, Swap · 9/13/15 · undo |
| 🔲 Dots & Boxes | `dots.rs` | 2–4 | 4×4 થી 7×7 dots · handicap |
| 🧠 Memory Match | `memory.rs` | 1–4 | Emoji, Shapes, Numbers · 4/6/8 · study time |
| ⚫ Checkers | `checkers.rs` | 2 | American 8×8, International 10×10 · forced capture, flying kings, undo |
| 🟤 Mancala | `mancala.rs` | 2 | Kalah, Pallanguzhi (એક round) · 3–6 બીજ |

- UI: `ScreenTableGrid.kt`; ગ્રહ: `SpaceBoardPlanets.kt`.
- Turn timer (10/20/30 સે.) local match માં છે, rooms માં નથી.
- Undo વાપરેલી જીતને ફક્ત 1 સિક્કો મળે. Solo Memory માં સિક્કા નથી.
- Room માં match draw થાય તો દરેકની stake પાછી મળે.
- બાકી: Sudoku, Word-search, Tier 2–4. Memory નો "Race" room mode પણ બાકી છે.
- ફોન પર test થયું નથી.

### Sudoku
4×4, 6×6, 9×9 with four levels (by number of givens) and always one solution. Solo, a daily puzzle from the date, or a Friends race (same puzzle, own board, 3 mistakes). The solution stays in Rust. Code: `core/src/games/table/sudoku.rs`, `ScreenTableSudoku.kt`.

### Word Search
Gujarati or English, four themes, 8×8 to 14×14; easy (across, down), medium (+ diagonals), hard (all 8). A cell holds one akshara, so ક્ષ or દ્રા stay together. Solo or a Friends race. Word lists are in `core/src/games/table/wordsearch.rs`.

## 🎯 Physics games (Tier 2)
- **Engine** (`core/src/sim/`): discs with friction, walls, pockets and a fixed 240 Hz step.
- **Carrom** (`core/src/games/table/carrom.rs`, `ScreenTableCarrom.kt`): classic singles and doubles, freestyle, solo practice; queen cover, striker foul, 1/3/5 boards or 25 points; 3 bot levels. The referee phone computes each flick and sends its positions, so all phones show the same shot. Doubles rooms return stakes.
- Carrom on screen: bigger pieces and pockets, a line showing where the hit coin will go, pocket animation and sounds.
- **Air Hockey** (`core/src/games/table/hockey.rs`, `ScreenTableHockey.kt`): real time; first to 5/7/11; classic or speed; 3 bot levels, two players on one phone, or a Friends room (the host phone runs the puck, about 30 updates a second). 7-second possession limit.
- **Pool & Snooker** (`core/src/games/table/pool.rs`, `ScreenTablePool.kt`): 8-Ball (called 8, ball in hand), 9-Ball (lowest ball first, push out, three fouls), Snooker (15 reds) and Six-red; top/back/side spin; best of 1/3/5; 3 bot levels; 2 or 4 players. Not yet: miss and free-ball rules, straight pool.
- **Sumo Arena** (`core/src/games/table/sumo.rs`, `ScreenTableSumo.kt`): real time push-them-off-the-ring for 2 to 8 wrestlers; circle or square ring, dash with cooldown, 1/3/5 lives, 60/120/180 s clock, shrinking ring, Big/Speed/Quick power-ups; 3 bot levels, two players on one phone, or a Friends room with bots filling empty places (the host phone computes the match).
- **Sumo Carrom** (`core/src/games/table/sumocarrom.rs`, `ScreenTableSumoCarrom.kt`): carrom without pockets; push rival coins over the edge; the board shrinks after every round; 4/6/9 coins, slow/normal/fast shrink, up to 3 shots a turn; 2 to 4 players, 3 bot levels, pass & play or a Friends room.
- **Orbit Golf** (`core/src/games/table/golf.rs`, `ScreenTableGolf.kt`): golf between planets whose gravity bends the ball; seeded courses and a daily course; 3/9/18 holes or endless (solo), 5/8/12 strokes a hole, three gravity strengths, path preview; solo, turns against bots or on one phone (up to 4), or a Friends race on the same course (up to 8).

## 🎵 Music
- `MusicScore.kt` composes an original theme for the home screen, space and each game, and synthesizes it on the phone: no audio files and no copyrighted songs. `Music.kt` plays the Music (beat) and Song (tune) layers in step.
- It pauses with the app and during full-screen ads, and stays silent if the player's own music is already playing. Settings has separate Music and Song switches and volumes (stored outside the game save).

### Effects, hint and room options
- **Effects** (`ScreenTableFx.kt`, looks only): piece drop, checkers slide, line/box growth, card flip, capture bursts, and confetti with fireworks for the winner. All skipped when reduced motion is on.
- **Hint ads**: 1 free hint per board match, 3 per Sudoku or Word Search; after that a rewarded ad adds the same number again.
- **Interstitial**: only when a finished match is left (rematch, new match or menu), at most once in 15 minutes.
- **Hint**: offline matches only (never in a Friends room; `tb_hint` also refuses the room slot). It marks the expert move; a hinted win pays 1 like an undo.
- **Friends room**: the host picks board size (mancala: seeds) and a 10/20/30 s turn timer. The host phone enforces it; on timeout the easy bot makes that move. Every move restarts the timer.
