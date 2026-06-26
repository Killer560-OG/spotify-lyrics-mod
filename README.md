# Spotify Lyrics Mod

A Fabric mod for Minecraft that displays the currently playing Spotify track
and its lyrics in the in-game chat. Requires a companion Node.js server
running locally to bridge the Spotify and Last.fm APIs.

---

## Versions

| Folder | Minecraft Version | Status |
|---|---|---|
| `versions/1.21.11/` | 1.21.11 | Stable |
| *(coming soon)* | 26.2 | In progress / untested |

Each version is a self-contained Fabric mod project with its own
`build.gradle` and `gradle.properties`. To build, `cd` into the version
folder and run:

```
./gradlew build
```

The output jar will appear in `build/libs/` (not committed to this repo).

---

## Downloads

Pre-built jars are attached to each [GitHub Release](../../releases).
They are not stored in this repository.

| Release | Jar |
|---|---|
| 1.21.11 stable | `spotify-lyrics-1.0.0-mc1.21.11.jar` |
| 26.2 port | Not yet released |

---

## Companion Server

The `server/` folder contains the Node.js server that bridges Spotify
and Last.fm APIs to serve lyrics to the mod.

**Setup:**
```
cd server
npm install
node server.js
```

A Windows shortcut (`Start Server.lnk`) is included at the repo root
for convenience.

---

## Repository Layout

```
versions/
  1.21.11/   — Fabric mod source for Minecraft 1.21.11
server/      — Companion Node.js server
jars/        — Local build staging only (gitignored, not committed)
```
