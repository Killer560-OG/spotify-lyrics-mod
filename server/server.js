const express = require("express");
const axios   = require("axios");
const fs      = require("fs");
const path    = require("path");

const app  = express();
const PORT = 8889;

// ── Credential config locations (checked in order) ───────────────────────────
//
// Primary:  %APPDATA%\.minecraft\config\spotify-lyrics-lastfm.json
//           Written by the Minecraft mod's in-game "Last.fm Setup" screen.
//
// Fallback: server\lastfm-config.json  (this folder, manual override)
//           Useful on non-Windows or if you prefer not to use the mod UI.
//
const MINECRAFT_CONFIG_PATH = process.env.APPDATA
  ? path.join(process.env.APPDATA, ".minecraft", "config", "spotify-lyrics-lastfm.json")
  : null;
const LOCAL_CONFIG_PATH = path.join(__dirname, "lastfm-config.json");

function loadConfig() {
  for (const filePath of [MINECRAFT_CONFIG_PATH, LOCAL_CONFIG_PATH]) {
    if (!filePath) continue;
    try {
      if (!fs.existsSync(filePath)) continue;
      const data = JSON.parse(fs.readFileSync(filePath, "utf8"));
      if (data.apiKey && data.username && data.apiKey.trim() && data.username.trim()) {
        const timingOffsetMs = (typeof data.timingOffsetMs === "number")
          ? Math.max(0, Math.min(15000, data.timingOffsetMs))
          : 5000;
        return {
          apiKey:          data.apiKey.trim(),
          username:        data.username.trim(),
          timingOffsetMs,
        };
      }
    } catch (_) {}
  }
  return null;
}

// ── State ─────────────────────────────────────────────────────────────────────

let currentLyric     = "";
let lastTrackKey     = null;
let syncedLyrics     = [];
// trackDetectTime: wall-clock ms when we first detected this track from Last.fm.
// The timing offset is NOT baked in here — it's applied dynamically in the
// elapsed-time calculation so that slider changes take effect immediately.
let trackDetectTime  = null;
let warnedNoConfig   = false;
let prevTimingOffset = null; // used to log when the slider value changes

// ── Last.fm / lyrics helpers ──────────────────────────────────────────────────

async function fetchNowPlaying(apiKey, username) {
  const res = await axios.get("https://ws.audioscrobbler.com/2.0/", {
    params: {
      method: "user.getrecenttracks",
      user: username,
      api_key: apiKey,
      format: "json",
      limit: 1,
    },
  });

  const tracks = res.data.recenttracks.track;
  if (!tracks || tracks.length === 0) return null;

  const track = Array.isArray(tracks) ? tracks[0] : tracks;
  const isPlaying = track["@attr"] && track["@attr"].nowplaying === "true";
  if (!isPlaying) return null;

  return {
    artist: track.artist["#text"],
    title:  track.name,
    album:  track.album["#text"],
  };
}

async function fetchLyrics(artist, title) {
  try {
    const res = await axios.get("https://lrclib.net/api/search", {
      params: { artist_name: artist, track_name: title },
    });
    if (!res.data || res.data.length === 0) return [];
    const match = res.data.find((r) => r.syncedLyrics) || res.data[0];
    if (!match || !match.syncedLyrics) return [];
    return parseLRC(match.syncedLyrics);
  } catch (_) {
    console.log("No synced lyrics found for this track.");
    return [];
  }
}

function parseLRC(lrc) {
  const result = [];
  for (const line of lrc.split("\n")) {
    const m = line.match(/\[(\d+):(\d+\.\d+)\](.*)/);
    if (m) {
      result.push({ time: parseInt(m[1]) * 60 + parseFloat(m[2]), text: m[3].trim() });
    }
  }
  return result;
}

function getCurrentLyric(elapsedSeconds) {
  let current = "";
  for (const line of syncedLyrics) {
    if (line.time <= elapsedSeconds) current = line.text;
    else break;
  }
  return current;
}

// ── Main poll loop ────────────────────────────────────────────────────────────

async function poll() {
  const config = loadConfig();

  if (!config) {
    if (!warnedNoConfig) {
      warnedNoConfig = true;
      console.log("\n⚠️  No Last.fm credentials found.");
      console.log("   -> In Minecraft, type /spotify, go to Last.fm Setup, and save your credentials.");
      console.log("   The server picks them up automatically once saved (no restart needed).\n");
      console.log("   Or edit server\\lastfm-config.json directly.");
    }
    return;
  }

  if (warnedNoConfig) {
    warnedNoConfig = false;
    console.log(`\nCredentials loaded! Last.fm user: ${config.username}`);
    console.log(`Timing offset: ${config.timingOffsetMs}ms (${(config.timingOffsetMs/1000).toFixed(1)}s)`);
    console.log("Waiting for a song to play on Spotify...\n");
  }

  // Log when the user changes the slider (offset changes between polls)
  if (prevTimingOffset !== null && prevTimingOffset !== config.timingOffsetMs) {
    console.log(`[SpotifyLyrics] Timing offset changed: ${prevTimingOffset}ms -> ${config.timingOffsetMs}ms (applied immediately)`);
  }
  prevTimingOffset = config.timingOffsetMs;

  try {
    const nowPlaying = await fetchNowPlaying(config.apiKey, config.username);

    if (!nowPlaying) {
      currentLyric  = "";
      lastTrackKey  = null;
      syncedLyrics  = [];
      trackDetectTime = null;
      return;
    }

    const trackKey = `${nowPlaying.artist}|||${nowPlaying.title}`;

    if (trackKey !== lastTrackKey) {
      if (lastTrackKey !== null) {
        const lastTitle = lastTrackKey.split("|||")[1];
        currentLyric = `And that was ${lastTitle}, now playing ${nowPlaying.title}`;
        setTimeout(() => { currentLyric = ""; }, 5000);
      }
      lastTrackKey   = trackKey;
      // Store the raw detection time with NO offset baked in.
      // The offset is applied dynamically in the elapsed calculation below,
      // so slider changes take effect immediately on the current song.
      trackDetectTime = Date.now();
      syncedLyrics    = await fetchLyrics(nowPlaying.artist, nowPlaying.title);
      console.log(`\n Now playing: ${nowPlaying.artist} - ${nowPlaying.title}`);
      console.log(`  Timing offset: ${config.timingOffsetMs}ms (${(config.timingOffsetMs/1000).toFixed(1)}s ahead in lyrics)`);
      if (syncedLyrics.length > 0) {
        console.log(`  Loaded ${syncedLyrics.length} lyric lines`);
      } else {
        console.log("  No synced lyrics available for this track");
      }
    }

    if (trackDetectTime && syncedLyrics.length > 0) {
      // elapsed = real time since we detected this track + offset (assumes song started offset-ms ago)
      // Using config.timingOffsetMs live here means slider changes apply immediately.
      const elapsed = (Date.now() - trackDetectTime) / 1000 + config.timingOffsetMs / 1000;
      const lyric   = getCurrentLyric(elapsed);
      if (lyric !== currentLyric) {
        currentLyric = lyric;
        if (lyric) console.log(`  >> ${lyric}`);
      }
    }
  } catch (err) {
    console.log("Poll error:", err.message);
  }
}

// ── HTTP endpoint ─────────────────────────────────────────────────────────────

app.get("/lyric", (req, res) => {
  res.json({ lyric: currentLyric });
});

// ── Start ─────────────────────────────────────────────────────────────────────

app.listen(PORT, "127.0.0.1", () => {
  console.log("Spotify Lyrics Mod - Companion Server");
  console.log("---------------------------------------");
  console.log(`Lyric endpoint : http://127.0.0.1:${PORT}/lyric`);
  if (MINECRAFT_CONFIG_PATH) {
    console.log(`Config primary : ${MINECRAFT_CONFIG_PATH}`);
  }
  console.log(`Config fallback: ${LOCAL_CONFIG_PATH}`);
  console.log();

  const config = loadConfig();
  if (config) {
    console.log(`Credentials loaded. Last.fm user: ${config.username}`);
    console.log(`Timing offset: ${config.timingOffsetMs}ms (${(config.timingOffsetMs/1000).toFixed(1)}s)`);
    console.log("Waiting for a song to play on Spotify...\n");
  } else {
    console.log("No credentials yet.");
    console.log("-> In Minecraft, type /spotify -> Last.fm Setup -> enter credentials -> Save.");
    console.log("   Or edit server\\lastfm-config.json directly.\n");
  }

  setInterval(poll, 2000);
  poll();
});
