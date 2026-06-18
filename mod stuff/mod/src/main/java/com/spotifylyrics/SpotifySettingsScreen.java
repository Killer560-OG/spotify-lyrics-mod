package com.spotifylyrics;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.SliderWidget;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

public class SpotifySettingsScreen extends Screen {

    private final Screen parent;
    private final boolean onLastFmPage;

    // Held so the Save button can read their current values
    private TextFieldWidget apiKeyField;
    private TextFieldWidget usernameField;

    // Slider step size: 0.5 s increments across 0–15 s = 30 steps
    private static final int STEP_MS    = 500;
    private static final int MAX_MS     = 15_000;
    private static final int NUM_STEPS  = MAX_MS / STEP_MS; // 30

    // ── Constructors ──────────────────────────────────────────────────────────

    public SpotifySettingsScreen(Screen parent) {
        this(parent, false);
    }

    public SpotifySettingsScreen(Screen parent, boolean onLastFmPage) {
        super(Text.literal(onLastFmPage ? "Last.fm Setup" : "Spotify Lyrics Settings"));
        this.parent       = parent;
        this.onLastFmPage = onLastFmPage;
    }

    // ── Widget setup ──────────────────────────────────────────────────────────

    @Override
    protected void init() {
        if (onLastFmPage) {
            initLastFmPage();
        } else {
            initSettingsPage();
        }
    }

    private void initSettingsPage() {
        int cx = this.width / 2;
        int y  = 40;

        this.addDrawableChild(ButtonWidget.builder(enabledText(), btn -> {
            SpotifyLyrics.enabled = !SpotifyLyrics.enabled;
            btn.setMessage(enabledText());
        }).dimensions(cx - 100, y, 200, 20).build());

        this.addDrawableChild(ButtonWidget.builder(destText(), btn -> {
            SpotifyLyrics.chatDestination = SpotifyLyrics.chatDestination.next();
            btn.setMessage(destText());
        }).dimensions(cx - 100, y + 24, 200, 20).build());

        this.addDrawableChild(ButtonWidget.builder(detailText(), btn -> {
            SpotifyLyrics.fullLyrics = !SpotifyLyrics.fullLyrics;
            btn.setMessage(detailText());
        }).dimensions(cx - 100, y + 48, 200, 20).build());

        this.addDrawableChild(ButtonWidget.builder(profanityText(), btn -> {
            SpotifyLyrics.profanityLevel = SpotifyLyrics.profanityLevel.next();
            btn.setMessage(profanityText());
        }).dimensions(cx - 100, y + 72, 200, 20).build());

        // Timing offset slider — 0 to 15 s in 0.5 s steps, auto-saves on change
        double normalizedOffset = (double) SpotifyLyrics.lyricTimingOffsetMs / MAX_MS;
        this.addDrawableChild(new SliderWidget(
                cx - 100, y + 96, 200, 20, timingOffsetText(), normalizedOffset) {
            @Override
            protected void updateMessage() {
                setMessage(timingOffsetText());
            }
            @Override
            protected void applyValue() {
                // Snap to nearest 0.5 s step
                int steps = (int) Math.round(this.value * NUM_STEPS);
                SpotifyLyrics.lyricTimingOffsetMs = steps * STEP_MS;
                SpotifyLyrics.LOGGER.info("[SpotifyLyrics] Lyric timing offset -> {}ms ({}.{}s)",
                    SpotifyLyrics.lyricTimingOffsetMs,
                    SpotifyLyrics.lyricTimingOffsetMs / 1000,
                    (SpotifyLyrics.lyricTimingOffsetMs % 1000) / 100);
                // Persist immediately — server re-reads on its next poll (within 2 s)
                SpotifyLyrics.saveConfig();
            }
        });

        this.addDrawableChild(ButtonWidget.builder(Text.literal("Last.fm Setup ->"), btn ->
            MinecraftClient.getInstance().setScreen(new SpotifySettingsScreen(parent, true))
        ).dimensions(cx - 100, y + 126, 200, 20).build());

        this.addDrawableChild(ButtonWidget.builder(Text.literal("Done"),
            btn -> this.close()
        ).dimensions(cx - 100, y + 150, 200, 20).build());
    }

    private void initLastFmPage() {
        int cx = this.width / 2;
        int y  = 55;

        apiKeyField = new TextFieldWidget(
            this.textRenderer, cx - 100, y, 200, 20, Text.literal("Last.fm API Key"));
        apiKeyField.setMaxLength(64);
        apiKeyField.setPlaceholder(Text.literal("Paste your API key here..."));
        apiKeyField.setText(SpotifyLyrics.lastFmApiKey);
        this.addDrawableChild(apiKeyField);

        usernameField = new TextFieldWidget(
            this.textRenderer, cx - 100, y + 46, 200, 20, Text.literal("Last.fm Username"));
        usernameField.setMaxLength(64);
        usernameField.setPlaceholder(Text.literal("Your Last.fm username..."));
        usernameField.setText(SpotifyLyrics.lastFmUsername);
        this.addDrawableChild(usernameField);

        this.addDrawableChild(ButtonWidget.builder(Text.literal("Save Credentials"), btn -> {
            SpotifyLyrics.lastFmApiKey   = apiKeyField.getText().trim();
            SpotifyLyrics.lastFmUsername = usernameField.getText().trim();
            SpotifyLyrics.saveConfig();
            MinecraftClient.getInstance().setScreen(new SpotifySettingsScreen(parent, false));
        }).dimensions(cx - 100, y + 80, 200, 20).build());

        this.addDrawableChild(ButtonWidget.builder(Text.literal("<- Back"), btn ->
            MinecraftClient.getInstance().setScreen(new SpotifySettingsScreen(parent, false))
        ).dimensions(cx - 100, y + 106, 200, 20).build());
    }

    // ── Rendering ─────────────────────────────────────────────────────────────

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

        int cx = this.width / 2;
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, cx, 20, 0xFFFFFF);

        if (onLastFmPage) {
            int y = 55;
            context.drawTextWithShadow(this.textRenderer,
                Text.literal("API Key"), cx - 100, y - 11, 0xAAAAAA);
            context.drawTextWithShadow(this.textRenderer,
                Text.literal("Username"), cx - 100, y + 35, 0xAAAAAA);
            context.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal("§7Need a key? -> last.fm/api/account/create"), cx, y + 70, 0x888888);
        }
    }

    // ── Close / navigation ────────────────────────────────────────────────────

    @Override
    public void close() {
        this.client.setScreen(parent);
    }

    // ── Label helpers ─────────────────────────────────────────────────────────

    private static Text enabledText() {
        return Text.literal("Mod Enabled: " + (SpotifyLyrics.enabled ? "§aON" : "§cOFF"));
    }

    private static Text destText() {
        return Text.literal("Chat Destination: §e" + SpotifyLyrics.chatDestination.displayName);
    }

    private static Text detailText() {
        return Text.literal("Lyrics Mode: §e" + (SpotifyLyrics.fullLyrics ? "Full Lyrics" : "Song Title Only"));
    }

    private static Text profanityText() {
        return Text.literal("Profanity Filter: §e" + SpotifyLyrics.profanityLevel.displayName);
    }

    // Reads from the live static field so the slider and updateMessage() always agree
    private static Text timingOffsetText() {
        double secs = SpotifyLyrics.lyricTimingOffsetMs / 1000.0;
        return Text.literal(String.format("Lyric Offset: §e%.1fs", secs));
    }
}
