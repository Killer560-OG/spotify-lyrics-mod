# Spotify Lyrics Mod — Handoff

## Project Overview

**Spotify Lyrics** is a client-side Fabric mod for Minecraft 1.21.11. It polls a local Node.js companion server every second for the currently playing Spotify lyric (fetched via Last.fm + timed lyrics from lrclib.net) and forwards it to chat (Party, All, Guild, or Co-op) via a configurable destination. Settings — including Last.fm credentials — are controlled via an in-game GUI screen opened with `/spotify`. The mod integrates with Mod Menu for convenient access from the mods list.

The entire distributable package (mod jar, companion server, instructions) lives in a single project folder. The project root has a clean user-facing layout — three files and one folder is all that's visible to recipients.

---

## Folder Structure (final, distribution-ready)

```
spotify-lyrics-template-1.21.11/          ← project root — zip and share this folder
├── spotify-lyrics-1.0.0.jar              ← mod jar (drop into Minecraft mods folder)
├── start.bat                             ← double-click to launch the companion server
├── HOW TO USE.txt                        ← full setup guide for new users
└── mod stuff/                            ← backend only; users never need to open this
    ├── mod/                              ← Java/Gradle source and build tooling
    │   ├── src/main/java/com/spotifylyrics/
    │   │   ├── SpotifyLyrics.java
    │   │   ├── ChatDestination.java
    │   │   ├── SpotifySettingsScreen.java
    │   │   ├── ProfanityLevel.java
    │   │   └── SpotifyModMenuIntegration.java
    │   ├── build/libs/
    │   │   ├── spotify-lyrics-1.0.0.jar
    │   │   └── spotify-lyrics-1.0.0-sources.jar
    │   ├── gradle/
    │   ├── .github/
    │   ├── build.gradle
    │   ├── gradle.properties
    │   ├── gradlew / gradlew.bat
    │   ├── settings.gradle
    │   └── HANDOFF.md                    ← this file (mod stuff/mod/HANDOFF.md)
    └── server/                           ← companion Node.js server
        ├── server.js                     ← main server — reads config, serves /lyric
        ├── lastfm-config.json            ← manual credential override (empty template)
        ├── package.json
        └── node_modules/                 ← dependencies pre-installed
```

**Important for future Claude Code sessions:**
- Gradle commands must be run from `mod stuff\mod\` — `cd "mod stuff\mod"` then `.\gradlew build`
- `gradlew.bat` uses `%~dp0` (its own directory) to find `gradle\wrapper\gradle-wrapper.jar`; one level deeper now but still self-relative, so it works fine
- After building, copy `mod stuff\mod\build\libs\spotify-lyrics-1.0.0.jar` to the project root
- This HANDOFF.md is at `mod stuff\mod\HANDOFF.md`

---

## Build & Deploy

From inside `mod stuff\mod\`:

```
cd "mod stuff\mod"
.\gradlew build
```

Built jar: `mod stuff\mod\build\libs\spotify-lyrics-1.0.0.jar`

**For distribution:** copy the jar to the project root only:
```
copy "build\libs\spotify-lyrics-1.0.0.jar" "..\..\spotify-lyrics-1.0.0.jar"
```

**For Hunter's personal testing** (deploy to mods folders too):
```
copy "build\libs\spotify-lyrics-1.0.0.jar" "%appdata%\.minecraft\mods\spotify-lyrics-1.0.0.jar"
copy "build\libs\spotify-lyrics-1.0.0.jar" "%appdata%\ModrinthApp\profiles\Hypixel Freakblock (1)\mods\spotify-lyrics-1.0.0.jar"
```

### Known mods folder locations (Hunter's PC)

| Launcher / Instance | Mods folder path |
|---|---|
| Default Minecraft Launcher | `C:\Users\Hunter\AppData\Roaming\.minecraft\mods\` |
| Modrinth — Hypixel Freakblock (1) | `C:\Users\Hunter\AppData\Roaming\ModrinthApp\profiles\Hypixel Freakblock (1)\mods\` |

Sources jar: `mod stuff\mod\build\libs\spotify-lyrics-1.0.0-sources.jar`

Key versions (see `gradle.properties`):

| Property | Value |
|---|---|
| `minecraft_version` | 1.21.11 |
| `yarn_mappings` | 1.21.11+build.6 |
| `loader_version` | 0.19.3 |
| `loom_version` | 1.17-SNAPSHOT |
| `fabric_api_version` | 0.141.4+1.21.11 |
| `modmenu_version` | 17.0.0 |

---

## Main Class Architecture

### `SpotifyLyrics` — implements `ClientModInitializer`

**Entry point:** `"client"` entrypoint in `fabric.mod.json` → `onInitializeClient()`.
This is required (not `"main"` / `ModInitializer`) so that `ClientCommandRegistrationCallback.EVENT`
registers at the right point in the client lifecycle and `/spotify` appears in autocomplete.

**`registerCommand()` — important implementation note:** The `/spotify` executes block uses
`mc.execute(() -> mc.setScreen(...))` rather than calling `setScreen` directly. Calling it
directly causes the screen to be immediately overwritten by the chat screen's own `setScreen(null)`
close call, which runs after the command returns. Deferring via `mc.execute()` schedules the
open for the next game tick, by which point the chat screen has fully closed.

**Settings fields** (package-private, written by the GUI, read by the poller):

| Field | Type | Default | Description |
|---|---|---|---|
| `enabled` | `volatile boolean` | `true` | Master on/off; when false, nothing sends |
| `chatDestination` | `volatile ChatDestination` | `PARTY` | Where to route messages |
| `fullLyrics` | `volatile boolean` | `true` | `true` = Full Lyrics, `false` = Song Title Only |
| `profanityLevel` | `volatile ProfanityLevel` | `ALL` | Which word set to censor against |
| `lastFmApiKey` | `volatile String` | `""` | Last.fm API key — persistent, loaded from config file at startup |
| `lastFmUsername` | `volatile String` | `""` | Last.fm username — persistent, same lifecycle |
| `lyricTimingOffsetMs` | `volatile int` | `5000` | How many ms to back-date trackStartTime when a new track is detected (0–15 000, 500 ms steps); compensates for Last.fm reporting delay. Persistent, auto-saved by the slider. |
| `CONFIG_FILE` | `Path` (static final) | — | `FabricLoader.getConfigDir() / "spotify-lyrics-lastfm.json"` — the shared config file (filename kept for backward compat even though it now holds more than credentials) |

**Private state fields:**

| Field | Type | Description |
|---|---|---|
| `inParty` | `volatile boolean` | Heuristic party-status tracker; default `false` |
| `serverWarned` | `volatile boolean` | Suppresses repeat "server not running" warnings |
| `lastLyric` | `volatile String` | Dedup guard — skips lines already sent |
| `LYRIC_URL` | `String` (static final) | `"http://127.0.0.1:8889/lyric"` |
| `HTTP_CLIENT` | `HttpClient` (static final) | Shared client, 2-second connect timeout |
| `MINIMAL_BANNED_WORDS` | `Set<String>` (static final) | Slurs + extreme sexual terms only (used by `MINIMAL` tier) |
| `ALL_BANNED_WORDS` | `Set<String>` (static final) | Full list: `MINIMAL_BANNED_WORDS` plus common everyday profanity (used by `ALL` tier) |
| `WORD_PATTERN` | `Pattern` (static final) | Tokenizer regex `[\w']+|[^\w']+` |
| `scheduler` | `ScheduledExecutorService` | Single daemon thread `SpotifyLyrics-Poller` |

**Methods:**

| Method | Description |
|---|---|
| `onInitializeClient()` | Entry point: calls `loadConfig()`, registers command + listeners, starts 1-second poller |
| `loadConfig()` | Reads `CONFIG_FILE` JSON; populates `lastFmApiKey`, `lastFmUsername`, `lyricTimingOffsetMs` (defaults to 5000 if field absent for backward compat) |
| `saveConfig()` | Writes all three persistent fields to `CONFIG_FILE` in one shot; called by both the Last.fm Save button and the timing slider's `applyValue()` |
| `registerCommand()` | Registers `/spotify` client command; uses `mc.execute()` to defer `setScreen` past the chat-close sequence |
| `registerChatListeners()` | Registers `ClientReceiveMessageEvents.CHAT` + `.GAME` → `updatePartyStatus` |
| `updatePartyStatus(String)` | Sets `inParty` true/false based on heuristic Hypixel chat phrases |
| `pollLyrics()` | Background: GET → parse JSON → dedup → gate checks → filter → send |
| `sendToChat(String)` | Queues `sendChatMessage(chatDestination.prefix + message)` on the main thread |
| `applyProfanityFilter(String)` | If `NONE`, returns input unchanged; otherwise filters using `MINIMAL_BANNED_WORDS` or `ALL_BANNED_WORDS` |

---

### `ChatDestination` — enum

Four options, each with a `prefix` string and `displayName`. Cycles via `next()`.

| Constant | Prefix | Display Name |
|---|---|---|
| `PARTY` | `"/pc "` | Party Chat |
| `ALL` | `"/ac "` | All Chat |
| `GUILD` | `"/gc "` | Guild Chat |
| `COOP` | `""` | Co-op / Plain |

---

### `SpotifySettingsScreen` — extends `Screen`

Opened by `/spotify` (with `null` parent) or by Mod Menu (with the Mod Menu screen as parent).

**Constructor:** `SpotifySettingsScreen(Screen parent)`

**Two pages** selected via `onLastFmPage` boolean in the constructor:

**Page 1 — Settings (default):**

| Widget | What it does |
|---|---|
| Mod Enabled: ON/OFF | Toggles `SpotifyLyrics.enabled`; label updates immediately |
| Chat Destination: \<name\> | Cycles `SpotifyLyrics.chatDestination` through the 4 options |
| Lyrics Mode: \<mode\> | Toggles `SpotifyLyrics.fullLyrics`; shows Full Lyrics or Song Title Only |
| Profanity Filter: \<tier\> | Cycles `SpotifyLyrics.profanityLevel` through ALL → MINIMAL → NONE |
| **Lyric Offset: X.Xs** (slider) | `SliderWidget` anonymous subclass. Drags 0.0-15.0 s in 0.5 s steps. `applyValue()` snaps `lyricTimingOffsetMs`, writes to Minecraft log confirming it fired, calls `saveConfig()`. Auto-saved; server picks up within 2 s. |
| Last.fm Setup -> | Opens a new `SpotifySettingsScreen(parent, true)` (Last.fm page) |
| Done | Calls `close()` → `client.setScreen(parent)` |

**Slider class note:** `net.minecraft.client.gui.widget.SliderWidget` (NOT `AbstractSliderWidget` -- doesn't exist in 1.21.11). Abstract with `protected double value` (0.0-1.0) and abstract `updateMessage()`/`applyValue()`. Confirmed via `javap -p` on the Minecraft jar.

**Root cause of slider 'doing nothing' (fixed):** The offset was previously baked into `trackStartTime` only on track-change, so adjusting the slider mid-song had zero effect. The config file showed the correct value (15000) confirming the mod side always worked; the bug was purely server-side. **Fix:** `trackDetectTime` now stores the raw detection time. The offset is applied live every poll: `elapsed = (Date.now() - trackDetectTime) / 1000 + config.timingOffsetMs / 1000`. Slider changes now take effect on the current song within 2 seconds.

**Page 2 — Last.fm Setup:**

| Widget | What it does |
|---|---|
| API Key text field | Pre-filled with `SpotifyLyrics.lastFmApiKey`; user pastes their Last.fm API key |
| Username text field | Pre-filled with `SpotifyLyrics.lastFmUsername`; user types their Last.fm username |
| Save Credentials | Calls `SpotifyLyrics.saveLastFmConfig(...)` then returns to page 1 |
| <- Back | Returns to page 1 without saving |

Page switching opens a **new screen instance** (`setScreen(new SpotifySettingsScreen(...))`) rather than rebuilding in-place, which avoids widget-list mutation issues.

**`render()`**: calls `super.render()`, draws title at y=20. On the Last.fm page, also draws field labels and a hint about getting an API key.  
**`close()`**: restores `parent` screen (or HUD if parent is null).

---

### `ProfanityLevel` — enum

Three tiers, cycled via `next()`. Controls which word set `applyProfanityFilter` uses.

| Constant | Display Name | Behavior |
|---|---|---|
| `ALL` | Block All Profanity | Uses `ALL_BANNED_WORDS`: full list including everyday swear words |
| `MINIMAL` | Block Minimal | Uses `MINIMAL_BANNED_WORDS`: slurs (racial, homophobic, transphobic, ableist) and explicit sexual insults (dick/dicks/dickhead, cocksucker, motherfucker); common profanity (fuck, shit, ass, bitch, etc.) passes through |
| `NONE` | Block None | `applyProfanityFilter` returns input unchanged; no censorship |

**Word set split:**
- `MINIMAL_BANNED_WORDS` — slurs (racial/ethnic, homophobic, transphobic, ableist), `cocksucker`, `motherfucker`/`motherfucking`, `dick`/`dicks`/`dickhead`, `nigger`/`nigga`/`niggas`, `thot`, `drug`/`drugs`
- `ALL_BANNED_WORDS` = `MINIMAL_BANNED_WORDS` + common everyday profanity (fuck, shit, ass, bitch, cunt, cock, pussy, bastard, jizz, cum, twat, wank, bollocks, arse, slut, whore, skank, etc.)

---

### `SpotifyModMenuIntegration` — implements `ModMenuApi`

Registered via the `"modmenu"` entrypoint in `fabric.mod.json`. Only called if Mod Menu is installed. Returns `SpotifySettingsScreen::new` as the config screen factory so the "Configure" button in Mod Menu's mod list opens the same settings screen.

---

## Sending Logic (polling gate checks)

```
lyric arrives from server
  │
  ├─ enabled == false?           → skip
  ├─ lyric is empty?             → skip
  ├─ lyric == lastLyric?         → skip (dedup)
  │
  ├─ starts with "And that was " → isTrackChange = true
  │   else fullLyrics == false?  → skip (title-only mode)
  │
  ├─ chatDestination == PARTY
  │   AND inParty == false?      → skip (party-status gate)
  │
  └─ applyProfanityFilter()
       └─ sendChatMessage(chatDestination.prefix + filteredLyric)
```

The `inParty` gate is **only enforced when `chatDestination == PARTY`**. Selecting All Chat, Guild Chat, or Co-op bypasses the party-status check entirely.

---

## Shared Config File — Source of Truth

**File:** `%APPDATA%\.minecraft\config\spotify-lyrics-lastfm.json`  
(Java side: `FabricLoader.getInstance().getConfigDir().resolve("spotify-lyrics-lastfm.json")`)  
(Filename kept for backward compatibility even though it now holds more than Last.fm credentials.)

**Full JSON shape:**
```json
{
  "apiKey":          "your-last-fm-api-key",
  "username":        "your-last-fm-username",
  "timingOffsetMs":  5000
}
```

| Field | Type | Default | Description |
|---|---|---|---|
| `apiKey` | string | `""` | Last.fm API key |
| `username` | string | `""` | Last.fm username |
| `timingOffsetMs` | integer | `5000` | Lyric timing offset in ms (0–15 000); controlled by the in-game slider |

**Written by:** `SpotifyLyrics.saveConfig()` — called by the Last.fm "Save Credentials" button AND by the timing slider's `applyValue()` on every step change.  
**Read by:** `SpotifyLyrics.loadConfig()` at mod startup; `server/server.js` on every 2-second poll cycle. The `timingOffsetMs` field defaults to 5000 if absent (backward compat with older config files that only have credentials).

**Server lookup order:**
1. `%APPDATA%\.minecraft\config\spotify-lyrics-lastfm.json` — primary (written by the mod)
2. `mod stuff\server\lastfm-config.json` — manual fallback; useful if APPDATA isn't set or for direct editing

**Manual fallback file:** `mod stuff\server\lastfm-config.json` — empty template (`{"apiKey":"","username":""}`). The `timingOffsetMs` field can also be placed here.

---

## Companion Server

**Location:** `mod stuff\server\server.js` (nested inside mod stuff alongside the Java source)  
**Start command (from project root):** `start.bat` — uses `node "%~dp0mod stuff\server\server.js"` so path is always relative to start.bat's own location  
**Direct start:** `cd "mod stuff\server" && node server.js`  
**Dependencies:** `node_modules/` pre-installed; re-run `npm install` in `mod stuff\server\` only if modules are missing

The mod polls a local HTTP server at:

```
GET http://127.0.0.1:8889/lyric
```

**Response JSON:**
```json
{ "lyric": "some lyric line" }
```

- Empty lyric `""` → skipped
- Same as previous lyric → skipped (dedup)
- Starts with `"And that was "` → track-change announcement, sent in all modes
- HTTP failure → one-time in-game warning in normal chat (not party chat)

**Server location (in this project):** `server\server.js`  
**Original source:** `C:\Users\Hunter\OneDrive\Desktop\Spotify-Server\` (kept as-is; the `server\` copy is the one in use)

---

## Data Flow

```
[Spotify] → [server.js (port 8889)]
                     ↑  GET /lyric every 1 s
            [SpotifyLyrics-Poller thread]
                     |
             dedup + gate checks
            (enabled, fullLyrics, inParty, chatDestination)
                     |
             applyProfanityFilter()
                     |
           [main game thread via client.execute()]
                     |
         sendChatMessage(chatDestination.prefix + filteredLyric)
                     |
       ┌─────────────┼───────────────┬──────────────┐
    /pc <lyric>  /ac <lyric>   /gc <lyric>   <lyric>
   (Party Chat) (All Chat)   (Guild Chat)  (Co-op/Plain)
```

---

## Mod Menu Integration

- **Dependency type:** `modCompileOnly` in `build.gradle` (not bundled in jar)
- **Runtime behavior:** If Mod Menu is installed, it reads the `"modmenu"` entrypoint and calls `SpotifyModMenuIntegration.getModConfigScreenFactory()`, which returns a factory for `SpotifySettingsScreen`. The mod appears in Mod Menu's list with a "Configure" button.
- **Without Mod Menu:** The `SpotifyModMenuIntegration` class is never loaded (Fabric only calls entrypoints for installed mods). No crash; `/spotify` command still works standalone.
- **`fabric.mod.json` declaration:** `"suggests": { "modmenu": "*" }` (soft dependency, not required)

---

## Known Constraints

- **Most settings are in-memory only.** `enabled`, `chatDestination`, `fullLyrics`, and `profanityLevel` reset to defaults on each game relaunch. There is no config file for them.
- **Last.fm credentials and timing offset are persistent** — saved to `.minecraft\config\spotify-lyrics-lastfm.json` and reloaded at every startup. The companion server also re-reads this file on every 2-second poll, so changes (including slider adjustments) take effect automatically without restarting the server.
- **Party detection is heuristic string-matching.** The mod scans incoming Hypixel chat messages for party phrases. It has no real party API; edge cases (disbanded while offline, non-English messages) may cause stale `inParty` state.
- **Profanity filtering is heuristic string-matching.** Exact lowercase word matches only; does not catch leetspeak, partial words, or unlisted terms.
- **Companion server must be running independently.** The mod does not start or manage `server.js`.

