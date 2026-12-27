# Sora Stone Combat Arena — Code-Only Game & Engine Specification

**Repository:** `darshandpatel63-prog/sora-stone-android`  
**Proposed module:** `Combat Arena`  
**Document status:** Offline part built on 2026-12-24; see the status table below  
**Core rule:** The complete game is built from source code. No Unity, Godot, Unreal, third-party game engine, imported sprite sheets, PNG/JPG character art, FBX/GLB models, downloaded maps, or pre-made animation packs.

---

## Implementation status (2026-12-24)

| Phase | State |
|---|---|
| 1 Offline engine | Built: fixed 60 Hz, platforms, walls, one-way, hazards, jetpack |
| 2 Combat | Built: 7 weapons, 3 grenades, head/torso/arm/leg damage, armor, melee combos, block, parry, dodge |
| 3 TDM | Built: 2v2-5v5, 10 arenas, lifts and moving platforms, score, timer, kill feed, result board (also Free For All and Training) |
| 4 Skills, pets, cosmetics | Built: 4 skills, 5 passives (pick 2), 4 pets, skins, weapon colours, mastery counter |
| 7 Battle Royale | Offline: 14-16 fighters, Solo/Duo/Squad with knock-down and revive, loot, shrinking zone, watch after elimination |
| 5 LAN (Friends rooms) | Built, not yet tested on phones: 2-8 players over Wi-Fi/hotspot, host-authoritative, TCP; team, co-op and free-for-all; bots fill and take over when a friend leaves |
| 6 Spectators | Built, not yet tested on phones: up to 4 per room, can join mid-match, follow any fighter; no bets |
| 8 Hotspot proof, 100+100 spectators | Not built |
| Replay | Built: last 8 s on the result screen, kept in memory only |
| Also not built | Slopes |
| Added 27 December 2026 | Free button placement (Style → Move buttons), four free attachments with trade-offs, arena vote in friends rooms |

### Play-test changes (26 December 2026)
- Fixed red FIRE button: hold = shoot the nearest visible enemy, drag = aim by hand.
- Player is kept in the middle of the screen; respawn spot is shown with a countdown.
- Borders: white = you, blue = team mate, red = enemy.
- Bot level now also changes damage (user request; this replaces the earlier "difficulty never changes damage" rule):
  Easy bots deal 35% to the player and take 160%, Normal 60% / 125%, Hard 100% / 100%.
- Health returns after 4 seconds without damage (not in Battle Royale).

Code: `core/src/games/combat_arena/`, `ScreenCombat.kt`, `CombatRenderer.kt`. Save key `combat` in `sora_stone_x_v1`; commands `cb_*`.

## 1. Product vision

Build an original 2D side-view multiplayer action shooter for Sora Stone. It may take inspiration from the *genre* of games such as Mini Militia and Call of Duty, but it must have its own title, characters, world design, weapons, maps, effects, interface, sounds, and balancing. Do not copy another game's name, logo, map layout, character, artwork, sound, or proprietary UI.

The game has two main match modes:

1. **Team Deathmatch (TDM):** Two teams fight in an arena. Players respawn during the match. First team to the score target, or the team with the higher score when time ends, wins.
2. **Battle Royale (BR):** Players or squads enter a large map, collect equipment, survive a shrinking danger zone, and fight until one player/team remains.

Additional modes should include Free-for-All, training range, private LAN rooms, and bot practice. The same movement, weapon, hitbox, inventory, and networking systems should be shared between modes rather than implementing each mode as a separate game engine.

## 2. Non-negotiable code-only rules

- All gameplay logic, physics, rendering, animation, maps, characters, weapons, pets, effects, UI icons, and sound generation must be produced by source code.
- Kotlin Canvas is the initial 2D drawing surface. Use Android platform APIs only for the device-facing layer.
- Rust is the authoritative home for deterministic gameplay rules, physics, hit detection, weapon rules, match rules, and server simulation.
- Use procedural geometry: polygons, circles, curves, line paths, gradients, deterministic noise, and code-generated shapes. Runtime-generated bitmaps are allowed only when created by our own code; they must not be imported art assets.
- Character animation is procedural: a code-defined skeleton/rig made of connected capsules, circles, and polygons, animated by joint angles and state machines.
- Sound effects are synthesized in code using Android audio APIs (or generated sample buffers). No downloaded gunshot/footstep/music files.
- Every map is described using data structures and generated geometry. Map variations can be generated from deterministic seeds and validated before play.
- No third-party *game engine*. Small general-purpose libraries may be considered only when they do not become a game engine dependency and are approved during implementation. Prefer Android SDK + Rust standard library for the initial version.

## 3. Fit with the existing repository

The current project already uses Rust for game logic and Kotlin for Android UI, Canvas drawing, touch, sound/haptics, and JNI. The proposed combat game should become a new isolated module and must not rewrite or break the existing puzzle games, Chess, AeroFlock, profile, ads, or room features.

Relevant existing locations:

- `core/src/games/` — Rust game modules.
- `core/src/engine.rs` and `core/src/session.rs` — existing shared game/session conventions.
- `app/src/main/java/com/sorastone/game/GameView.kt` — existing Canvas drawing approach.
- `app/src/main/java/com/sorastone/game/NativeCore.kt` — Kotlin/JNI bridge pattern.
- `app/src/main/java/com/sorastone/game/RoomNet.kt` — existing casual-room network code.

**Important separation:** `RoomNet.kt` is a TCP/JSON room hub designed for score/chat/board snapshots and casual room coordination. It is not the real-time shooter transport or authoritative combat simulation. Do not simply increase its socket limit and use it for a shooter. Create a separate binary UDP gameplay transport and Rust combat server. Existing room concepts, room codes, roster UI, and some lobby/spectator UX may be reused only after review.

## 4. Proposed module structure

```text
core/src/games/combat_arena/
  mod.rs
  constants.rs
  math2d.rs
  world.rs
  map_data.rs
  map_generator.rs
  collision.rs
  physics.rs
  character.rs
  animation.rs
  movement.rs
  weapons.rs
  projectiles.rs
  damage.rs
  hitboxes.rs
  armor.rs
  melee.rs
  skills.rs
  pets.rs
  inventory.rs
  loot.rs
  teams.rs
  modes/
    mod.rs
    tdm.rs
    battle_royale.rs
    free_for_all.rs
  bots.rs
  match_state.rs
  interest.rs
  snapshot.rs
  replay.rs
  tests/

app/src/main/java/com/sorastone/game/combat/
  CombatScreen.kt
  CombatRenderer.kt
  CombatControls.kt
  CombatHud.kt
  CombatAnimation.kt
  CombatAudio.kt
  CombatNet.kt
  CombatDiscovery.kt
  CombatRoomUi.kt
  CombatSpectatorUi.kt
  CombatSettings.kt
```

Names may be adjusted to match the repository's final module conventions, but the separation of simulation, presentation, networking, and modes must remain.

## 5. 2D engine architecture

### 5.1 Simulation and rendering are separate

- Rust owns the game state and advances it using a fixed simulation time step.
- Kotlin reads compact render snapshots from Rust and draws them on Canvas.
- Rendering must never decide whether a bullet hit, a player died, a cooldown ended, or a match was won.
- The host/server owns the final state in multiplayer. Client-side movement prediction is only a visual responsiveness aid; the server corrects it.
- Offline practice can run the exact same Rust simulation locally without a network connection.

### 5.2 Coordinate system and camera

- Use world coordinates independent from screen pixels.
- Positive X moves right; positive Y moves down (or convert consistently at the renderer boundary).
- Camera follows the local player with look-ahead, dead-zone smoothing, and map bounds.
- Support zoom presets for normal play and spectator mode.
- Keep the game readable on small Android screens: large controls, high-contrast silhouettes, configurable HUD scale, left/right-handed layouts, and safe-area handling.

### 5.3 Fixed-step loop

- Initial offline simulation target: fixed 60 Hz.
- Initial network server target: fixed 60 Hz for small/medium sessions; performance tests may validate a lower server tick (for example 30 Hz) for large 100-player rooms if required.
- Rendering target: device refresh rate (60/90/120 Hz where available), independently of simulation.
- Use a fixed accumulator; never allow frame-rate changes to alter movement speed or damage.
- Clamp large frame pauses after Android app background/resume and reconcile from the server.

### 5.4 Physics

Implement a deterministic 2D platform/action physics layer:

- Horizontal acceleration, maximum run speed, friction, air control, jump impulse, gravity, fall speed limit, and landing state.
- Optional jetpack/thrust meter with fuel, recharge, heat, and cooldown rules. Do not make unlimited flight the default in competitive ranked matches.
- Slopes and one-way platforms where a map needs them.
- Solid platforms, walls, ceilings, ladders/ropes if included, moving platforms, doors, lifts, and code-generated hazards.
- Collision shapes: AABB for static geometry; circles/capsules for moving actors and hit detection; swept collision for fast projectiles to prevent tunnelling.
- Broad phase: spatial hash/grid for nearby collision candidates. Narrow phase: exact shape tests.
- Deterministic collision ordering and stable entity IDs so server replays and tests are repeatable.
- No ragdoll gore. Death can use a simple stylised knockback/fade/respawn animation.

## 6. Player character, controls, and animation

### 6.1 Procedural character rig

Create a code-defined 2D rig with torso, head, upper/lower arms, hands, upper/lower legs, feet, and optional backpack/jetpack. Each piece is drawn from vector geometry and connected through joint pivots. Body proportions, colors, face patterns, hair/helmet, clothes, armor, and accessories are data-driven.

### 6.2 Player actions

- Idle, run, stop, crouch, jump, fall, land, climb, jetpack thrust, aim up/down, fire, reload, switch weapon, throw grenade, punch, kick, block, dodge, hurt, downed (BR team mode if enabled), revive, celebrate, and death.
- Touch controls: left movement pad; jump; crouch/slide; jetpack; fire; aim/weapon direction; reload; weapon switch; grenade/throwable; melee; skill; pet skill.
- Support optional auto-fire for suitable weapons, aim assist settings, and controller mapping later. Ranked mode must use fair, bounded aim assist.
- Every control must be remappable and scalable.

### 6.3 Movement fairness

All movement values are server-validated. Clients send input intentions, not final positions. Limit speed, acceleration, fire rate, air control, jump count, dash count, and jetpack energy on the server.

## 7. Combat, weapons, and weapon skins

### 7.1 Weapon families

Use original, data-driven weapon definitions. Initial families:

- Sidearms: light pistol, burst pistol.
- SMGs: fast close-range weapon.
- Assault rifles: balanced automatic and burst variants.
- Shotguns: short-range spread.
- Marksman/sniper: slow, high-precision, limited ammunition.
- LMG: heavy sustained fire with movement/reload trade-offs.
- Explosive launchers: rockets or bouncing/impact projectiles with splash radius.
- Throwables: frag-style grenade, smoke, flash/stun, decoy, and map utility items.
- Melee: fists, gloves, batons or other original fictional close-combat gear.

Weapon names and silhouettes must be original rather than copies of branded real-world weapon models.

### 7.2 Weapon system fields

Each weapon is defined by code/data fields such as:

- `id`, display name, category, rarity, unlock rule.
- Damage profile, range, falloff, fire interval, burst size, spread, recoil, reload duration, magazine size, reserve ammo, projectile speed, projectile radius, blast radius, and travel/drop behavior.
- Fire mode, aim behavior, movement penalty, sound synthesis profile, muzzle effect profile, and animation state.
- Optional attachment slots only if balance and interface remain manageable.

The server validates ammunition, cooldowns, reload timing, line of sight, projectile lifetime, and rate limits. Client animations cannot create extra bullets.

### 7.3 Gun skills and skins

- Weapon skins: colorways, materials, patterns, engraved effects, muzzle cosmetics, and elimination effects. Skins must not enlarge hitboxes or hide the weapon silhouette.
- Weapon mastery: earned by using a weapon. Unlock cosmetics, badges, titles, and optional side-grade loadout variants.
- If weapon perks change stats, ranked mode must use tightly bounded side-grades or normalized competitive stats. No paid or rare skin may give a damage advantage.
- Attachments/perks are visible to opponents where gameplay-relevant; no invisible stat bonuses.

## 8. Body-part hitboxes and damage (COD-style detail)

Implement server-side articulated hit regions attached to the character rig. At minimum:

1. Head / helmet.
2. Upper torso / chest.
3. Lower torso / abdomen.
4. Left and right arms.
5. Left and right legs.

Each region has its own hitbox shape, armor coverage, damage multiplier, and optional temporary gameplay effect. Suggested *starting balance values only* (must be tuned by tests):

| Hit region | Base multiplier | Possible gameplay effect |
|---|---:|---|
| Head | 2.0× | Helmet absorbs part of the hit; no permanent effect |
| Upper/lower torso | 1.0× | Main health damage; vest/armor applies |
| Arms | 0.75× | Brief weapon sway/reload penalty only if enabled |
| Legs | 0.80× | Brief movement slow only if enabled |

Rules:

- Use a non-graphic presentation: no gore, dismemberment, or realistic injury simulation.
- Damage is calculated on the server using the hit region at the shot's authoritative time.
- Add helmet/vest durability, penetration categories, fall damage, explosive splash damage, and friendly-fire policy as match settings.
- Use a server-side shot rewind/lag-compensation window only after measuring LAN latency; cap the rewind window and never trust a client-provided hit result.
- In spectator replay, show the server-confirmed hit region and damage number.
- Accessibility option: reduce or disable hit-flash, camera shake, and screen effects.

## 9. Karate, boxing, and close-combat moves

Create a separate melee combat state machine rather than treating punches as ordinary bullets.

Initial moves:

- Jab, cross, hook, uppercut.
- Front kick, side kick, low kick.
- Block/guard, timed parry, dodge step, short dash, and counter window.
- Optional short combo chains (for example jab → cross → hook) with stamina and recovery rules.

Each move defines startup frames, active frames, recovery frames, stamina cost, range, hit arc, pushback, damage, block response, and cooldown. Server validates the move state and hit arc. Keep combos responsive but prevent animation cancelling exploits and infinite stun-lock. Karate/boxing presentation should be stylised, original, and non-graphic.

## 10. Character skills and class loadouts

Build skills as data-driven abilities with server-validated cooldowns and resource costs.

Example categories:

- Mobility: short dash, controlled jetpack burst, faster vault.
- Defense: temporary shield, brief damage reduction, emergency slide.
- Recon: short-range pulse that reveals a limited area; no permanent wall-hack.
- Support: small team utility, ammo drop, or brief team mark.
- Combat utility: controlled grenade/throwable modifier or reload specialization.

Loadout rule proposal:

- 1 active skill + 2 passive traits per character.
- No combination may grant permanent invisibility, unlimited ammunition, unlimited flight, or unavoidable damage.
- Cooldowns and effects are enforced by the server.
- Competitive modes use the same power budget across unlock tiers.

## 11. Pets: skins, skills, and progression

Pets are companion entities that follow the player through procedural animation. They must not block bullets, reveal all enemies, or make the player hitbox larger.

Pet types can have different silhouettes and movement styles: small drone, mechanical beetle, fox-like companion, bird-like companion, mini rover, or other original designs. All are generated from vector geometry.

Pet features:

- Pet skins, colors, trails, idle animations, victory poses, and emotes.
- Pet skill slot with a cooldown: brief ammo pickup assist, small loot ping, short defensive pulse, or limited-area support ping.
- Pet skill activation is server-approved and visible to nearby opponents when it affects combat.
- Pet mastery unlocks cosmetic animations and badges.
- Pet abilities must be balanced and disabled or normalized in ranked playlists when they create unfair information advantages.

## 12. Maps — many different styles, all procedural/code-built

A map is a versioned data definition plus generated geometry, not a picture. Each map needs spawn validation, collision tests, safe paths, weapon/loot placement rules, spectator camera bounds, and a deterministic seed.

Initial map family ideas:

1. **Dust Harbor:** docks, containers, cranes, water-edge hazards.
2. **Neon Rooftops:** multi-level city roofs, bridges, vents, lift platforms.
3. **Jungle Ruins:** trees, ruins, caves, vines, uneven platforms.
4. **Frost Base:** snow platforms, ice-sliding surfaces, indoor/outdoor sections.
5. **Desert Canyon:** cliffs, tunnels, bridges, sandstorm visibility zones.
6. **Iron Factory:** conveyors, lifts, vents, machine hazards, cover.
7. **Sky Islands:** floating platforms, wind zones, vertical traversal.
8. **Metro Works:** tunnels, station platforms, moving train hazards.
9. **Coastal Fort:** walls, towers, courtyards, narrow passages.
10. **Underground Mine:** mine shafts, lifts, rails, low-ceiling combat zones.
11. **Training Grid:** target lanes, movement course, weapon and melee drills.
12. **BR Wildlands:** large connected terrain with multiple POIs and a shrinking safe zone.

Map system requirements:

- Support small TDM arenas, medium arenas, and large BR maps using the same world representation.
- Generate decorative geometry using deterministic procedural rules: rocks, plants, signs, pipes, clouds, lights, water patterns, and sky backgrounds.
- Procedural visual variation must never change the collision layout unexpectedly between clients. The server sends the map ID and seed; every client rebuilds the exact same layout.
- Separate gameplay collision from decoration. Decorations cannot accidentally block movement or shots.
- Add a map rotation system and custom-room map voting.
- Add map validation: no spawn traps, unreachable loot, out-of-bounds spawn points, broken collision, or impossible BR safe-zone placement.
- Destructible cover, if added later, must have server-owned health and synchronized state. Start with static cover for reliability.

## 13. Game modes and match rules

### 13.1 Team Deathmatch

- Two teams; support configurable small-team and large-team formats.
- Respawn after a short delay at a validated safe spawn.
- Score by eliminations; optional assist/support score.
- Match ends at score target or time limit.
- Spawn selection uses enemy distance, line of sight, recent deaths, and team balance.
- Friendly fire can be disabled by default and configured in private rooms.
- Kill feed, team scoreboard, match summary, MVP and fair-play stats.

### 13.2 Battle Royale

- Solo, Duo, and Squad playlists.
- Large procedural map with named points of interest.
- Lobby, countdown, deployment/start phase, loot phase, shrinking danger zone, late-game zone, final circle, and results.
- Weapon/ammo/armor/utility loot tables use deterministic server RNG.
- Elimination, spectator transition, team revive/downed option, and final winner announcement.
- Safe-zone damage and movement are server-controlled.
- Drop/landing animation can be procedural; no imported parachute asset required.
- For 100-player rooms, the world must use spatial interest management so every phone does not receive every projectile and every distant animation.

### 13.3 Additional modes

- Free-for-All.
- Private LAN custom match.
- Offline training range with stationary and moving bots.
- Bot match for learning weapons, movement, melee, and maps.
- Tournament brackets can be added after reliable match hosting and result validation.

## 14. Multiplayer networking — separate high-performance system

### 14.1 Authority model

Use a **server-authoritative** design. The host/server simulates final player positions, collisions, projectiles, damage, skills, pet effects, loot, score, BR zone, and match outcome. Clients send timestamped input commands. They never send trusted health, kills, bullet hits, inventory changes, or final positions.

This reduces desynchronization and basic cheating. Client-side prediction and interpolation are used for smooth visuals, while the server remains authoritative.

### 14.2 Transport

- UDP binary packets for high-frequency gameplay inputs and snapshots.
- TCP (or another reliable control channel) for room join, authentication handshake, roster, match setup, and non-time-critical messages.
- Reliable event layer over UDP for events that must arrive (weapon switch, match phase, inventory change), with sequence numbers, acknowledgements, retries, and duplicate protection.
- Unreliable sequenced packets for continuously refreshed movement/aim data; stale updates are discarded.
- Packet version, room ID, player ID, sequence, tick, message type, and bounds checks in every packet.
- Keep packets compact; avoid JSON strings for per-frame gameplay traffic.
- Rate-limit malformed packets and disconnect abusive clients.

### 14.3 Tick and bandwidth strategy

Initial tuning targets, to be validated on real devices:

- Client input send: up to 20–30 updates/second.
- Server simulation: 60 Hz for small sessions; test 30–60 Hz under high player counts.
- Player snapshots: about 15–20/second for nearby entities, with delta compression.
- Spectator snapshots: about 5–10/second with reduced detail.
- Use interest management: send only relevant nearby players, projectiles, and state. BR spectators should follow a player/team or use a controlled overview feed, not receive a firehose of every world detail.
- Do not broadcast every player's full state to every connected device at 60 Hz. That design will not scale.
- Compress repeated values, quantize positions/angles, batch entities, and reuse buffers.

### 14.4 Host roles

- **Small hotspot room:** one Android phone hosts the authoritative Rust simulation and plays as a player or host spectator.
- **Larger router room:** allow a dedicated local LAN host/server process on a capable device. It does not need a GPU; it needs enough CPU, RAM, network interface, cooling, and a stable power supply. The router only connects devices; it does not run game physics or act as the game server.
- No public cloud server and no internet connection are required for LAN matches.
- The app should show clearly whether a room is Phone-hosted or Dedicated-LAN-hosted.

## 15. Hotspot and router capacity requirements

### 15.1 Mobile hotspot

- Players and spectators use the same hotspot client capacity. For example, if the hotspot can accept 10 remote devices, the room cannot host 10 players plus 100 spectators; all remote devices share that AP limit.
- App room capacity must be dynamic and must never exceed the measured/available network association capacity or the host's tested simulation capacity.
- Where Android exposes Soft AP capability information to an ordinary app, read it. Some Soft AP configuration/capability APIs are system/privileged APIs, so do not assume every Play Store app can read or change the hotspot's maximum-client setting.
- Do not promise that the game can raise the phone's hotspot limit. The operating system, phone vendor, Wi-Fi chipset, carrier policy, and user settings can impose limits.
- If no reliable maximum is exposed, let the host choose a conservative room limit and admit clients as they connect. Show a clear full-room message and live connected count.
- Use capacity tiers only as validated presets, for example 4, 8, 12, or 20 total remote devices. A tier is enabled only after that host device passes sustained latency/thermal/load tests. These are test targets, not guaranteed universal hotspot capacities.
- Host load guard: stop new joins or reduce snapshot rate if CPU, frame time, packet loss, latency, or temperature crosses safe thresholds.

### 15.2 Wi-Fi router / LAN

The requested high-capacity target is:

- Up to **100 active players**.
- Up to **100 read-only spectators**.
- Up to **200 remote connected devices total**, excluding the server host if it is wired or otherwise not counted as a Wi-Fi station.

This is a high-capacity design target, not a guarantee that any ordinary home router or Android phone can support it. It requires:

- An access point/router rated and configured for at least 200 concurrent stations with enough airtime and bandwidth; enterprise-grade or multiple coordinated APs may be necessary.
- Client/AP isolation disabled for the game LAN.
- A capable wired or stable LAN server host, preferably Ethernet-connected to the router/AP.
- Spatial interest management, delta snapshots, spectator level-of-detail, and packet-rate limits.
- Real 100-player + 100-spectator tests with physical devices or network emulation plus a final physical WLAN validation.

A consumer router's advertised Wi-Fi speed is not the same as its supported concurrent-client capacity. An AP may allow many associations but still perform poorly under simultaneous low-latency game traffic. The game must show tested capacity, not a marketing number.

### 15.3 Capacity admission algorithm

`roomCapacity = min(apClientBudget, serverTestedBudget, gameModeBudget, hostUserLimit)`

- `apClientBudget`: verified network client allowance where available; otherwise conservatively configured and empirically observed.
- `serverTestedBudget`: highest player+spectator count that the current host profile has passed in stress tests.
- `gameModeBudget`: mode-specific tested cap (TDM and BR may differ).
- `hostUserLimit`: host's chosen limit.

Players and spectators have separate counters but consume the same total connection budget. Never silently evict a player to admit a spectator.

## 16. Spectator system — up to 100 on the high-capacity LAN target

- Spectator role is read-only and receives no gameplay input authority.
- Spectators can choose a player, team, or permitted overview camera.
- Follow camera, free camera (if allowed), minimap, kill feed, scoreboard, match phase, and replay controls.
- Delay spectator view by a configurable short delay (for example 2–5 seconds) in competitive rooms to reduce live team-information abuse.
- Spectator bandwidth uses lower-rate snapshots and lower visual detail than player clients.
- Match host can allow/disable spectators and set a maximum spectator count.
- A player eliminated in BR can transition to spectator without creating a second network connection.
- Spectators do not count as players for TDM teams or BR survivor count, but they do count toward AP and server connection capacity.
- Up to 100 spectators is a dedicated-LAN stress-test target, not a promise for phone hotspot sessions.

## 17. LAN discovery, join, and reconnection

- Discover rooms using Android Network Service Discovery (NSD) where supported, plus manual room code/IP fallback.
- Room QR code can encode LAN address/port, room token, protocol version, and room expiry. Never put a reusable account secret into a QR code.
- No internet account/login required for a private LAN match.
- Join roles: Player or Spectator.
- Room token is random, short-lived, and rate-limited against guessing.
- Reconnection token binds a returning device to its prior session; expires after a short grace period.
- Do not trust player name, skin, weapon, inventory, or score sent by a client without validation.
- Display network quality, ping, packet loss, role, room size, and host type.

## 18. Bots and offline play

- Bots use the same movement, weapon, collision, damage, and skill rules as human players.
- AI stages: patrol, seek cover, track visible enemy, aim, fire, reload, retreat, use skill, melee, collect loot, avoid BR zone.
- Navigation starts with waypoint/region graphs and line-of-sight checks; advanced pathfinding can be added later.
- Difficulty changes reaction delay, aim error, decision quality, and aggression—not health or hidden damage bonuses.
- Training must work completely offline.

## 19. Visual style and procedural graphics

- Use a readable stylised/vector look with strong silhouettes and layered depth.
- Generate sky gradients, parallax backgrounds, clouds, light beams, dust, sparks, muzzle flashes, smoke, bullet trails, hit markers, explosions, water patterns, vegetation, and map props from code.
- Draw characters and pets from a procedural bone rig; draw weapons from vector primitives.
- Map geometry and decoration are generated from seeded functions so every client renders the same map.
- Add low/medium/high effects settings. High player-count rooms automatically reduce distant particles, cosmetic pet details, and nonessential animations.
- Provide color-blind palettes and independent team color/shape markers; do not rely on color alone.

## 20. Procedural audio

Use code-generated waveforms/envelopes/noise for:

- Weapon firing by weapon family, reloads, dry-fire, projectile launch, impact, explosion, footsteps by surface, jump/landing, jetpack, melee contact/block, skill activation, pet cues, UI sounds, and match alerts.
- Use distance/occlusion filtering for nearby combat sounds.
- Audio settings: master, effects, UI, music/ambience (if generated), vibration, mute, and reduced audio mode.
- The audio engine must not create a large number of unmanaged threads or buffers.

## 21. Security, fairness, and reliability

- Server-authoritative positions, damage, cooldowns, ammunition, loot, skills, pets, match results, BR zone, and score.
- Reject impossible speed, impossible fire rate, duplicate sequence numbers, replayed commands, invalid weapon IDs, out-of-range hits, and impossible inventory changes.
- Do not expose admin/host commands to ordinary clients.
- Private LAN play still needs room-token protection and host confirmation; LAN does not mean every connected device is trusted.
- Avoid client-side economy rewards for online combat until results are validated. Do not let offline save edits create ranked rewards.
- Save only necessary local settings and cosmetic unlock progress; explain that LAN sessions do not require internet accounts.
- Graceful handling for calls, app backgrounding, battery saver, network change, host exit, and device thermal throttling.

## 22. Performance and quality gates

No target capacity is considered complete based only on unit tests or simulated bots. Use a staged acceptance plan:

| Test gate | Required proof before enabling it in the app |
|---|---|
| Offline engine | Deterministic Rust tests; stable 60 Hz simulation on target phones |
| 2–4 LAN devices | Real-device join, combat, disconnect, reconnect, and spectator tests |
| 8 LAN devices | 30-minute match; no crashes; acceptable ping, packet loss, heat, and battery |
| 12–20 hotspot devices | Repeated physical hotspot tests on more than one phone model; cap only enabled on passing hosts |
| 32–64 router devices | Dedicated LAN server and AP stress tests; packet and CPU profiling |
| 100 players | Full match simulation plus physical WLAN validation, no unbounded queues or server tick collapse |
| 100 players + 100 spectators | 200-connection test with player and spectator traffic simultaneously; separate spectator bandwidth profile; sustained test, not a brief join test |

Measure server tick time, CPU, RAM, packet send/receive rate, packet loss, ping distribution, queue depth, reconnect rate, frame time, device temperature, and battery drain.

## 23. Development phases

### Phase 0 — Repository-safe design and tests

- Add this module plan and technical decision record.
- Keep existing game modules untouched.
- Add protocol versioning and tests before networking implementation.

### Phase 1 — Offline 2D engine foundation

- Math, fixed-step loop, world coordinates, collision, movement, camera, map geometry.
- One training map and one procedural character.
- Deterministic Rust unit tests.

### Phase 2 — Combat foundation

- One pistol, one rifle, one shotgun, projectiles, reload/ammo, hitboxes, head/torso/arm/leg damage.
- Melee jab/kick/block and basic animations.
- Offline bots and a training range.

### Phase 3 — TDM playable alpha

- Team selection, spawn logic, score/timer, kill feed, scoreboard, match result.
- Three different procedural TDM maps.
- Character skin and weapon skin pipeline.

### Phase 4 — Skills, pets, and expanded arsenal

- Character active/passive skills, pet companion/skill, gun mastery, more weapons and melee combos.
- Cosmetic-only first; balance-sensitive stats later.

### Phase 5 — Small LAN multiplayer

- Dedicated UDP gameplay protocol, TCP/control handshake, host-authoritative simulation, join code, room list, reconnect, spectators.
- Validate 2–4 then 8 devices.

### Phase 6 — Hotspot capacity adaptation

- AP capability integration where permitted, user-configured fallback, live counters, admission control, host thermal/load guards.
- Test 8, 12, and 20 total remote clients across actual phone models. Enable only validated capacities.

### Phase 7 — Battle Royale

- Large map generator, POIs, loot, armor, shrinking safe zone, solo/duo/squad, spectator transition, elimination/results.
- Add interest management before increasing player cap.

### Phase 8 — High-capacity LAN and spectator scaling

- Dedicated LAN server mode, packet batching, interest management, delta snapshots, spectator LOD/delay.
- Load test 32/64, then 100 players, then 100 players + 100 spectators.
- The 200-device target remains hidden/disabled until real acceptance tests pass.

### Phase 9 — Content expansion and polish

- Additional maps, procedural decoration variants, weapons, skins, pets, animation states, sound profiles, accessibility, replay/highlights, tournament tools.

## 24. Explicit non-goals for the first release

- No internet matchmaking or cloud-hosted server.
- No Unity/Godot/Unreal or imported game engine.
- No imported art, sprite sheet, 3D model, sound, or animation packs.
- No 100+ connection claim on a normal Android phone/hotspot.
- No implementation of every map, weapon, pet, and skill before the first complete TDM match works.
- No copying of Mini Militia or Call of Duty copyrighted assets, maps, UI, names, or characters.

## 25. Technical references

- Android Wi-Fi Soft AP capabilities and device-dependent maximum clients: https://source.android.com/docs/core/connect/wifi-softap
- Android `WifiManager.startLocalOnlyHotspot` behavior and limitations: https://developer.android.com/reference/android/net/wifi/WifiManager#startLocalOnlyHotspot(android.net.wifi.WifiManager.LocalOnlyHotspotCallback,android.os.Handler)
- Android `SoftApConfiguration` maximum-client behavior and capability APIs (some controls require system-level access): https://developer.android.com/reference/android/net/wifi/SoftApConfiguration
- Server-authoritative game networking overview: https://docs-multiplayer.unity3d.com/netcode/current/learn/dealing-with-latency/ (architecture reference only; Unity is not a project dependency)
- Snapshot interpolation and client prediction concepts: https://snapnet.dev/blog/netcode-architectures-part-3-snapshot-interpolation/

---

## Final decision

Build **Sora Stone Combat Arena** as an original, code-only 2D game module using the repository's Rust + Kotlin + Canvas architecture. Start with a complete offline TDM prototype, then add melee/body-part damage, skills/pets/skins, LAN multiplayer, and finally BR and high-capacity spectator scaling. Treat 8–20 hotspot clients as device-tested adaptive targets. Treat 100 players + 100 spectators as a dedicated high-capacity LAN target that requires a capable local server and access point, and do not advertise it as supported until the 200-connection acceptance test passes.
