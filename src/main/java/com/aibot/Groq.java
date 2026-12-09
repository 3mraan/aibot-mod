package com.aibot;

import com.google.gson.*;
import java.net.URI;
import java.net.http.*;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.*;

public class Groq {
    static final String BASE = "https://api.groq.com/openai/v1";
    static final HttpClient H = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    static List<String> models = new ArrayList<>();
    static long fetchedAt = 0;
    static String best = null;

    static int rank(String id) {
        String s = id.toLowerCase();
        if (s.contains("8b") || s.contains("instant") || s.contains("gemma")) return 2;
        if (s.contains("70b") || s.contains("120b") || s.contains("maverick") || s.contains("kimi")
                || s.contains("32b") || s.contains("scout") || s.contains("versatile")) return 0;
        return 1;
    }

    static synchronized List<String> models() throws Exception {
        if (!models.isEmpty() && System.currentTimeMillis() - fetchedAt < 600_000) return models;
        HttpRequest r = HttpRequest.newBuilder(URI.create(BASE + "/models"))
                .header("Authorization", "Bearer " + Cfg.key).GET().build();
        HttpResponse<String> res = H.send(r, BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new Exception("models list failed: HTTP " + res.statusCode() + " (تأكد من المفتاح)");
        List<String> l = new ArrayList<>();
        for (JsonElement e : JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonArray("data")) {
            String id = e.getAsJsonObject().get("id").getAsString();
            String s = id.toLowerCase();
            if (s.contains("whisper") || s.contains("guard") || s.contains("tts") || s.contains("orpheus") || s.contains("safeguard")) continue;
            l.add(id);
        }
        l.sort(Comparator.comparingInt(Groq::rank));
        models = l;
        fetchedAt = System.currentTimeMillis();
        return l;
    }

    /** Tries every available model in order until one works. */
    public static String chat(JsonArray messages) throws Exception {
        List<String> ms = new ArrayList<>(models());
        if (best != null && ms.remove(best)) ms.add(0, best);
        String last = "no models";
        for (String m : ms) {
            try {
                JsonObject b = new JsonObject();
                b.addProperty("model", m);
                b.add("messages", messages);
                b.addProperty("temperature", 0.3);
                b.addProperty("max_tokens", 900);
                HttpRequest r = HttpRequest.newBuilder(URI.create(BASE + "/chat/completions"))
                        .timeout(Duration.ofSeconds(40))
                        .header("Authorization", "Bearer " + Cfg.key)
                        .header("Content-Type", "application/json")
                        .POST(BodyPublishers.ofString(b.toString())).build();
                HttpResponse<String> res = H.send(r, BodyHandlers.ofString());
                if (res.statusCode() != 200) { last = m + " -> HTTP " + res.statusCode(); continue; }
                String c = JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonArray("choices")
                        .get(0).getAsJsonObject().getAsJsonObject("message").get("content").getAsString();
                best = m;
                return c;
            } catch (Exception e) { last = m + " -> " + e; }
        }
        fetchedAt = 0;
        throw new Exception("كل الموديلات فشلت: " + last);
    }
}
