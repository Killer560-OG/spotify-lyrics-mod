@rem ============================================================
@rem  start.bat -- Spotify Lyrics Server Launcher
@rem
@rem  Starts the companion Node.js server that reads the currently
@rem  playing Spotify track via Last.fm and serves timed lyric lines
@rem  to the Minecraft mod at http://127.0.0.1:8889/lyric.
@rem
@rem  Keep the window that opens running the whole time you play.
@rem  Close it when you're done with Spotify Lyrics.
@rem ============================================================

@echo off
start "Spotify Lyrics Server" cmd /k "node ""%~dp0mod stuff\server\server.js"""
