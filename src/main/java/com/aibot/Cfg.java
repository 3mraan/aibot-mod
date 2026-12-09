package com.aibot;

import com.google.gson.*;
import java.nio.file.*;

public class Cfg {
    public static String key = "";

    public static void load() {
        try {
            Files.createDirectories(AiBotMod.DIR);
            Path p = AiBotMod.DIR.resolve("config.json");
            if (!Files.exists(p)) Files.writeString(p, "{\n  \"groq_api_key\": \"PUT_YOUR_GROQ_KEY_HERE\"\n}\n");
            JsonObject o = JsonParser.parseString(Files.readString(p)).getAsJsonObject();
            key = o.get("groq_api_key").getAsString().trim();
        } catch (Exception e) { e.printStackTrace(); }
        String env = System.getenv("GROQ_API_KEY");
        if (env != null && !env.isBlank()) key = env.trim();
    }

    public static boolean hasKey() { return !key.isEmpty() && !key.startsWith("PUT_"); }
}
