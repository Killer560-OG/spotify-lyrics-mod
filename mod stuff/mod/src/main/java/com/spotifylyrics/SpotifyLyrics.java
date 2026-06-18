package com.spotifylyrics;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SpotifyLyrics implements ClientModInitializer {
    public static final String MOD_ID = "spotify-lyrics";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    // ── In-game settings (in-memory, reset on relaunch) ───────────────────────
    static volatile boolean enabled = true;
    static volatile ChatDestination chatDestination = ChatDestination.PARTY;
    static volatile boolean fullLyrics = true;
    static volatile ProfanityLevel profanityLevel = ProfanityLevel.ALL;

    // ── Persistent settings (written to CONFIG_FILE) ──────────────────────────
    static volatile String lastFmApiKey       = "";
    static volatile String lastFmUsername     = "";
    // Lyric timing offset in milliseconds (0–15 000).
    // Compensates for the delay between a song starting and Last.fm reporting it.
    // Default 5 000 ms = 5 s. User-adjustable via the in-game slider.
    static volatile int lyricTimingOffsetMs = 5_000;

    // Shared config file read by both the mod and companion server.
    // Lives at .minecraft/config/spotify-lyrics-lastfm.json.
    // (Name kept for backward compatibility; file now also holds timingOffsetMs.)
    static final Path CONFIG_FILE =
        FabricLoader.getInstance().getConfigDir().resolve("spotify-lyrics-lastfm.json");

    // ── Internal state ────────────────────────────────────────────────────────
    private static volatile boolean inParty      = false;
    private static volatile boolean serverWarned = false;
    private static volatile String  lastLyric    = "";

    // HTTP
    private static final String LYRIC_URL = "http://127.0.0.1:8889/lyric";
    private static final HttpClient HTTP_CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();

    // ── Profanity word sets ───────────────────────────────────────────────────

    static final Set<String> MINIMAL_BANNED_WORDS;
    static {
        Set<String> w = new HashSet<>(Arrays.asList(
            "nigger", "nigga", "niggas",
            "spic", "spics",
            "chink", "chinks",
            "kike", "kikes",
            "cracker",
            "wetback",
            "beaner",
            "gook",
            "raghead", "towelhead",
            "honky",
            "wop",
            "kraut",
            "fag", "faggot", "faggots",
            "dyke", "dykes",
            "tranny",
            "retard", "retarded", "retards",
            "spastic",
            "cocksucker",
            "motherfucker", "motherfucking",
            "dick", "dicks", "dickhead",
            "thot",
            "drug", "drugs"
        ));
        MINIMAL_BANNED_WORDS = Collections.unmodifiableSet(w);
    }

    static final Set<String> ALL_BANNED_WORDS;
    static {
        Set<String> w = new HashSet<>(MINIMAL_BANNED_WORDS);
        w.addAll(Arrays.asList(
            "fuck", "fucking", "fucked", "fucker", "fucks",
            "shit", "shitting", "shitty", "bullshit", "shithead",
            "ass", "asshole", "jackass", "dumbass", "smartass",
            "bitch", "bitches", "bitchy",
            "cunt", "cunts",
            "cock", "cocks",
            "pussy", "pussies",
            "bastard", "bastards",
            "jizz", "cum",
            "twat", "twats",
            "wank", "wanker", "wanked", "wanking",
            "bollocks",
            "arse", "arsehole",
            "slut", "sluts",
            "whore", "whores",
            "skank"
        ));
        ALL_BANNED_WORDS = Collections.unmodifiableSet(w);
    }

    private static final Pattern WORD_PATTERN = Pattern.compile("[\\w']+|[^\\w']+");

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "SpotifyLyrics-Poller");
        t.setDaemon(true);
        return t;
    });

    // ── Entry point ───────────────────────────────────────────────────────────

    @Override
    public void onInitializeClient() {
        loadConfig();
        registerCommand();
        registerChatListeners();
        scheduler.scheduleAtFixedRate(this::pollLyrics, 1, 1, TimeUnit.SECONDS);
        LOGGER.info("[SpotifyLyrics] Initialized.");
    }

    // ── Config persistence (shared with companion server) ─────────────────────

    static void loadConfig() {
        try {
            if (Files.exists(CONFIG_FILE)) {
                JsonObject obj = JsonParser.parseString(Files.readString(CONFIG_FILE)).getAsJsonObject();
                lastFmApiKey      = obj.has("apiKey")         ? obj.get("apiKey").getAsString()      : "";
                lastFmUsername    = obj.has("username")       ? obj.get("username").getAsString()    : "";
                lyricTimingOffsetMs = obj.has("timingOffsetMs")
                    ? Math.max(0, Math.min(15_000, obj.get("timingOffsetMs").getAsInt()))
                    : 5_000;
            }
        } catch (Exception e) {
            LOGGER.warn("[SpotifyLyrics] Could not read config: {}", e.getMessage());
        }
    }

    // Writes all persistent settings to CONFIG_FILE in one shot.
    // Called by: Last.fm Setup "Save Credentials" button AND the timing slider.
    static void saveConfig() {
        try {
            Files.createDirectories(CONFIG_FILE.getParent());
            JsonObject obj = new JsonObject();
            obj.addProperty("apiKey",         lastFmApiKey.trim());
            obj.addProperty("username",       lastFmUsername.trim());
            obj.addProperty("timingOffsetMs", lyricTimingOffsetMs);
            Files.writeString(CONFIG_FILE, new Gson().toJson(obj));
        } catch (Exception e) {
            LOGGER.warn("[SpotifyLyrics] Could not save config: {}", e.getMessage());
        }
    }

    // ── /spotify command ──────────────────────────────────────────────────────

    private void registerCommand() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("spotify")
                .executes(ctx -> {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    mc.execute(() -> mc.setScreen(new SpotifySettingsScreen(null)));
                    return 1;
                })));
    }

    // ── Party detection ───────────────────────────────────────────────────────

    private void registerChatListeners() {
        ClientReceiveMessageEvents.CHAT.register(
            (message, signedMessage, sender, params, receptionTimestamp) ->
                updatePartyStatus(message.getString()));
        ClientReceiveMessageEvents.GAME.register(
            (message, overlay) ->
                updatePartyStatus(message.getString()));
    }

    private static void updatePartyStatus(String text) {
        if (text.contains("joined the party") || text.contains("You have joined") ||
            text.contains("You'll be partied with") || text.contains("created a party")) {
            inParty = true;
        } else if (text.contains("You left the party") || text.contains("The party was disbanded") ||
                   text.contains("You have been kicked from the party") || text.contains("disbanded the party")) {
            inParty = false;
        }
    }

    // ── Polling loop (background thread) ─────────────────────────────────────

    private void pollLyrics() {
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(LYRIC_URL))
                    .timeout(Duration.ofSeconds(2))
                    .GET()
                    .build();
            String body  = HTTP_CLIENT.send(request, HttpResponse.BodyHandlers.ofString()).body();
            String lyric = JsonParser.parseString(body).getAsJsonObject().get("lyric").getAsString();

            serverWarned = false;

            if (!enabled || lyric.isEmpty() || lyric.equals(lastLyric)) return;
            lastLyric = lyric;

            boolean isTrackChange = lyric.startsWith("And that was ");
            if (!isTrackChange && !fullLyrics) return;
            if (chatDestination == ChatDestination.PARTY && !inParty) return;

            sendToChat(applyProfanityFilter(lyric));

        } catch (Exception e) {
            if (!serverWarned) {
                serverWarned = true;
                MinecraftClient client = MinecraftClient.getInstance();
                if (client != null && client.player != null) {
                    client.execute(() -> client.player.sendMessage(
                        Text.literal("§c[SpotifyLyrics] Could not connect to companion server. Is server.js running?"),
                        false));
                }
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private static void sendToChat(String message) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client != null && client.player != null) {
            String full = chatDestination.prefix + message;
            client.execute(() -> client.player.networkHandler.sendChatMessage(full));
        }
    }

    private static String applyProfanityFilter(String input) {
        if (profanityLevel == ProfanityLevel.NONE) return input;

        Set<String> banned = (profanityLevel == ProfanityLevel.MINIMAL)
            ? MINIMAL_BANNED_WORDS : ALL_BANNED_WORDS;

        StringBuilder out = new StringBuilder(input.length());
        Matcher m = WORD_PATTERN.matcher(input);
        while (m.find()) {
            String token = m.group();
            if (Character.isLetter(token.charAt(0))) {
                String stripped = token.replaceAll("[^a-zA-Z]", "").toLowerCase();
                if (banned.contains(stripped)) {
                    out.append(token.charAt(0));
                    for (int i = 1; i < token.length(); i++) out.append('*');
                    continue;
                }
            }
            out.append(token);
        }
        return out.toString();
    }
}
