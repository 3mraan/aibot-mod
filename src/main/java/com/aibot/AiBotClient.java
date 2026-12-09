package com.aibot;

import com.google.gson.*;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import javax.sound.sampled.*;
import java.io.ByteArrayOutputStream;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;

/** Push-to-talk: hold V, speak, release. Audio -> Groq Whisper -> "/aibot say <text>". */
public class AiBotClient implements ClientModInitializer {
    static TargetDataLine line;
    static ByteArrayOutputStream buf;
    static volatile boolean rec = false;
    static final AudioFormat FMT = new AudioFormat(16000, 16, 1, true, false);

    @Override
    public void onInitializeClient() {
        Cfg.load();
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if (mc.player == null || mc.screen != null) return;
            boolean down = InputConstants.isKeyDown(mc.getWindow(), GLFW.GLFW_KEY_V);
            if (down && !rec) start(mc);
            else if (!down && rec) stop(mc);
        });
    }

    static void start(Minecraft mc) {
        try {
            line = AudioSystem.getTargetDataLine(FMT);
            line.open(FMT); line.start();
            buf = new ByteArrayOutputStream();
            rec = true;
            mc.player.displayClientMessage(Component.literal("🎤 بسمعك..."), true);
            Thread t = new Thread(() -> {
                byte[] b = new byte[4096];
                while (rec) { int n = line.read(b, 0, b.length); if (n > 0) buf.write(b, 0, n); }
            });
            t.setDaemon(true); t.start();
        } catch (Exception e) { rec = false; mc.player.displayClientMessage(Component.literal("§cالمايك مش شغال: " + e.getMessage()), true); }
    }

    static void stop(Minecraft mc) {
        rec = false;
        line.stop(); line.close();
        byte[] pcm = buf.toByteArray();
        if (pcm.length < 16000) return; // < 0.5s
        mc.player.displayClientMessage(Component.literal("⏳ بترجم الصوت..."), true);
        new Thread(() -> {
            try {
                String text = transcribe(wav(pcm)).replace("\n", " ").replace("\"", "").trim();
                if (text.isEmpty()) return;
                mc.execute(() -> { if (mc.player != null) mc.player.connection.sendCommand("aibot say " + text); });
            } catch (Exception e) {
                mc.execute(() -> { if (mc.player != null) mc.player.displayClientMessage(Component.literal("§cفشل تحويل الصوت: " + e.getMessage()), false); });
            }
        }).start();
    }

    static byte[] wav(byte[] pcm) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int len = pcm.length;
        try {
            o.write("RIFF".getBytes()); w32(o, 36 + len); o.write("WAVEfmt ".getBytes()); w32(o, 16);
            w16(o, 1); w16(o, 1); w32(o, 16000); w32(o, 32000); w16(o, 2); w16(o, 16);
            o.write("data".getBytes()); w32(o, len); o.write(pcm);
        } catch (Exception ignored) {}
        return o.toByteArray();
    }
    static void w32(ByteArrayOutputStream o, int v) { o.write(v); o.write(v >> 8); o.write(v >> 16); o.write(v >> 24); }
    static void w16(ByteArrayOutputStream o, int v) { o.write(v); o.write(v >> 8); }

    static String transcribe(byte[] wav) throws Exception {
        if (!Cfg.hasKey()) throw new Exception("مفيش مفتاح Groq في config/aibot/config.json");
        String B = "----aibot" + System.nanoTime();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        field(o, B, "model", "whisper-large-v3-turbo");
        field(o, B, "language", "ar");
        field(o, B, "response_format", "text");
        o.write(("--" + B + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"a.wav\"\r\nContent-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        o.write(wav);
        o.write(("\r\n--" + B + "--\r\n").getBytes(StandardCharsets.UTF_8));
        HttpRequest r = HttpRequest.newBuilder(URI.create("https://api.groq.com/openai/v1/audio/transcriptions"))
                .header("Authorization", "Bearer " + Cfg.key)
                .header("Content-Type", "multipart/form-data; boundary=" + B)
                .POST(HttpRequest.BodyPublishers.ofByteArray(o.toByteArray())).build();
        HttpResponse<String> res = HttpClient.newHttpClient().send(r, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (res.statusCode() != 200) throw new Exception("HTTP " + res.statusCode());
        return res.body();
    }
    static void field(ByteArrayOutputStream o, String B, String k, String v) throws Exception {
        o.write(("--" + B + "\r\nContent-Disposition: form-data; name=\"" + k + "\"\r\n\r\n" + v + "\r\n").getBytes(StandardCharsets.UTF_8));
    }
}
