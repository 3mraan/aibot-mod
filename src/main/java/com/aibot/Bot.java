package com.aibot;

import com.google.gson.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

public class Bot {
    static MinecraftServer server;
    static Mob mob;
    static UUID owner;
    static int deaths = 0;
    static final int MAX_DEATHS = 5;

    static final Deque<JsonObject> queue = new ArrayDeque<>();
    static JsonObject cur;
    static int curTicks;
    static boolean thinking, goal;
    static long lastThink;
    static String pending;
    static final Map<String, Integer> inv = new LinkedHashMap<>();
    static final List<String> lessons = new ArrayList<>();
    static final List<String> results = new ArrayList<>();
    static final JsonArray hist = new JsonArray();
    static final Gson GSON = new Gson();

    static { loadLessons(); }

    // ---------------- lessons (what the owner taught the bot) ----------------
    static void loadLessons() {
        try {
            Path p = AiBotMod.DIR.resolve("lessons.json");
            if (Files.exists(p)) for (JsonElement e : JsonParser.parseString(Files.readString(p)).getAsJsonArray()) lessons.add(e.getAsString());
        } catch (Exception ignored) {}
    }
    static void saveLessons() {
        try { Files.createDirectories(AiBotMod.DIR); Files.writeString(AiBotMod.DIR.resolve("lessons.json"), GSON.toJson(lessons)); }
        catch (Exception ignored) {}
    }
    static void forget() { lessons.clear(); hist.asList().clear(); saveLessons(); msgOwner("§eالبوت نسي كل حاجة اتعلمها."); }

    // ---------------- helpers ----------------
    static ServerPlayer ownerP() { return server == null || owner == null ? null : server.getPlayerList().getPlayer(owner); }
    static void msgOwner(String s) { ServerPlayer p = ownerP(); if (p != null) p.sendSystemMessage(Component.literal(s)); }
    static void say(String s) { if (s != null && !s.isBlank()) msgOwner("§b[البوت] §f" + s); }
    static void res(String s) { results.add(s); if (results.size() > 12) results.remove(0); }
    static void title(ServerPlayer p, String t, String sub) {
        p.connection.send(new ClientboundSetTitlesAnimationPacket(10, 160, 40));
        p.connection.send(new ClientboundSetSubtitleTextPacket(Component.literal(sub)));
        p.connection.send(new ClientboundSetTitleTextPacket(Component.literal(t)));
    }
    static String path(Block b) { return BuiltInRegistries.BLOCK.getKey(b).getPath(); }
    static String s(JsonObject a, String k) { return a.has(k) && !a.get(k).isJsonNull() ? a.get(k).getAsString() : ""; }
    static double n(JsonObject a, String k, double def) { try { return a.has(k) ? a.get(k).getAsDouble() : def; } catch (Exception e) { return def; } }
    static JsonObject msg(String role, String content) { JsonObject o = new JsonObject(); o.addProperty("role", role); o.addProperty("content", content); return o; }
    static void add(String k, int c) { inv.merge(k, c, Integer::sum); }
    static boolean take(String name, int c) {
        String key = null;
        for (String k : inv.keySet()) {
            boolean ok = name.equals("planks") ? k.endsWith("_planks") : name.equals("log") ? k.endsWith("_log") : k.equals(name);
            if (ok && inv.get(k) >= c) { key = k; break; }
        }
        if (key == null) return false;
        inv.merge(key, -c, Integer::sum);
        if (inv.get(key) <= 0) inv.remove(key);
        return true;
    }

    // ---------------- spawn / control ----------------
    static void newGame(ServerPlayer p) { deaths = 0; inv.clear(); hist.asList().clear(); spawn(p); msgOwner("§aالبوت دخل. عنده " + MAX_DEATHS + " فرص (موتات)."); }

    static void spawn(ServerPlayer p) {
        server = p.level().getServer();
        owner = p.getUUID();
        if (mob != null && mob.isAlive()) mob.discard();
        ServerLevel lv = (ServerLevel) p.level();
        Husk_helper:
        {
            Mob h = (Mob) EntityType.HUSK.create(lv, EntitySpawnReason.COMMAND);
            if (h == null) break Husk_helper;
            h.setPos(p.getX() + 2, p.getY(), p.getZ());
            h.setCustomName(Component.literal("AI Bot"));
            h.setCustomNameVisible(true);
            h.setPersistenceRequired();
            h.addEffect(new MobEffectInstance(MobEffects.FIRE_RESISTANCE, MobEffectInstance.INFINITE_DURATION, 0, false, false));
            lv.addFreshEntity(h);
            mob = h;
        }
        queue.clear(); cur = null; goal = false; thinking = false;
    }

    static void stop() { queue.clear(); cur = null; goal = false; say("وقفت."); }

    static void hear(ServerPlayer p, String text) {
        server = p.level().getServer();
        if (mob == null || !mob.isAlive()) { p.sendSystemMessage(Component.literal("§eاكتب /aibot spawn الأول")); return; }
        owner = p.getUUID();
        p.sendSystemMessage(Component.literal("§7[أنت] " + text));
        pending = text; goal = true; queue.clear(); cur = null; results.clear();
    }

    // ---------------- AI brain ----------------
    static String sys() {
        return """
You control an AI player in Minecraft 1.21.11 inside a YouTube video. You are a beginner: you know ONLY basic controls (walk, mine blocks, place blocks, attack, craft simple things).
You do NOT know the goal of the game, its progression, or strategies. Do exactly what the owner tells you, step by step, and learn from what he teaches.
Reply with ONLY one JSON object, no other text:
{"say":"short reply in Egyptian Arabic or empty","learn":"one new rule/fact the owner just taught you, else empty","actions":[...],"continue":true/false}
Actions (max 6 per reply):
 {"type":"goto","x":0,"y":64,"z":0}
 {"type":"follow"}
 {"type":"mine","block":"oak_log","count":5}   (block id without minecraft: ; "log" matches any log)
 {"type":"place","block":"cobblestone","x":0,"y":64,"z":0}
 {"type":"attack","target":"zombie"}            (entity id or player name)
 {"type":"craft","item":"crafting_table","count":1}   (known: planks, stick, crafting_table, furnace, chest, bucket, wooden/stone/iron/diamond pickaxe and sword)
 {"type":"smelt","item":"raw_iron","count":3}          (raw_iron, raw_gold, cobblestone, sand)
 {"type":"wait","ticks":40}
 {"type":"say","text":"..."}
Set continue=true if you want to see the results and keep working toward the owner's goal. Set continue=false when finished or when you wait for the owner.
If you are unsure what to do, ask the owner using "say" with continue=false. Never invent knowledge you were not taught.
Lessons the owner taught you so far: """ + GSON.toJson(lessons);
    }

    static JsonObject state(ServerPlayer p) {
        ServerLevel lv = (ServerLevel) mob.level();
        JsonObject st = new JsonObject();
        st.add("bot_pos", GSON.toJsonTree(new int[]{mob.getBlockX(), mob.getBlockY(), mob.getBlockZ()}));
        st.add("owner_pos", GSON.toJsonTree(new int[]{p.getBlockX(), p.getBlockY(), p.getBlockZ()}));
        st.addProperty("health", mob.getHealth());
        st.addProperty("deaths_so_far", deaths);
        st.addProperty("max_deaths", MAX_DEATHS);
        st.addProperty("day_time", lv.getDayTime() % 24000);
        st.addProperty("dimension", lv.dimension().toString());
        st.add("inventory", GSON.toJsonTree(inv));
        Map<String, Integer> near = new HashMap<>();
        BlockPos o = mob.blockPosition();
        for (int dx = -8; dx <= 8; dx++) for (int dy = -6; dy <= 6; dy++) for (int dz = -8; dz <= 8; dz++) {
            BlockState b = lv.getBlockState(o.offset(dx, dy, dz));
            if (!b.isAir()) near.merge(path(b.getBlock()), 1, Integer::sum);
        }
        Map<String, Integer> top = new LinkedHashMap<>();
        near.entrySet().stream().sorted((x, y) -> y.getValue() - x.getValue()).limit(14).forEach(e -> top.put(e.getKey(), e.getValue()));
        st.add("nearby_blocks", GSON.toJsonTree(top));
        return st;
    }

    static void think() {
        ServerPlayer p = ownerP();
        if (thinking || mob == null || p == null) return;
        if (System.currentTimeMillis() - lastThink < 1500) return;
        if (!Cfg.hasKey()) { say("حط مفتاح Groq في config/aibot/config.json وبعدين اعمل ريستارت للعبة."); goal = false; return; }
        thinking = true; lastThink = System.currentTimeMillis();
        JsonObject st = state(p);
        st.addProperty("owner_said", pending == null ? "" : pending);
        st.add("last_results", GSON.toJsonTree(results));
        pending = null; results.clear();
        hist.add(msg("user", st.toString()));
        while (hist.size() > 12) hist.remove(0);
        JsonArray msgs = new JsonArray();
        msgs.add(msg("system", sys()));
        for (JsonElement e : hist) msgs.add(e.deepCopy());
        CompletableFuture.supplyAsync(() -> { try { return Groq.chat(msgs); } catch (Exception e) { return "ERR:" + e.getMessage(); } })
            .thenAccept(r -> server.execute(() -> apply(r)));
    }

    static void apply(String r) {
        thinking = false;
        if (r.startsWith("ERR:")) { say("§c" + r.substring(4)); goal = false; return; }
        try {
            String c = r.replaceAll("(?s)<think>.*?</think>", "");
            c = c.substring(c.indexOf('{'), c.lastIndexOf('}') + 1);
            JsonObject o = JsonParser.parseString(c).getAsJsonObject();
            hist.add(msg("assistant", c));
            if (pending != null) return; // owner spoke again meanwhile -> think again with the new order
            say(s(o, "say"));
            String l = s(o, "learn");
            if (!l.isBlank()) { lessons.add(l); saveLessons(); }
            if (o.has("actions")) { int i = 0; for (JsonElement e : o.getAsJsonArray("actions")) { if (i++ >= 6) break; queue.add(e.getAsJsonObject()); } }
            boolean cont = o.has("continue") && o.get("continue").getAsBoolean();
            goal = cont && !queue.isEmpty();
            if (queue.isEmpty()) goal = false;
        } catch (Exception e) { say("§cمفهمتش رد الموديل، جرب تاني."); goal = false; }
    }

    // ---------------- tick ----------------
    static void tick(MinecraftServer sv) {
        server = sv;
        if (mob == null || !mob.isAlive()) return;
        mob.setTarget(null);
        ServerLevel lv = (ServerLevel) mob.level();
        if (cur == null && !queue.isEmpty()) { cur = queue.poll(); curTicks = 0; }
        if (cur != null) {
            curTicks++;
            boolean done;
            try { done = step(cur, lv); } catch (Exception e) { res("error in " + s(cur, "type") + ": " + e); done = true; }
            if (done) cur = null;
        } else {
            mob.getNavigation().stop();
            if (goal) think();
            else if (pending != null) { goal = true; }
        }
    }

    static boolean step(JsonObject a, ServerLevel lv) {
        String t = s(a, "type");
        switch (t) {
            case "goto": {
                double x = n(a, "x", mob.getX()), y = n(a, "y", mob.getY()), z = n(a, "z", mob.getZ());
                if (curTicks == 1 || curTicks % 40 == 0) mob.getNavigation().moveTo(x, y, z, 1.0);
                if (mob.distanceToSqr(x, y, z) < 6) { res("arrived"); return true; }
                if (curTicks > 600) { res("goto timeout"); return true; }
                return false;
            }
            case "follow": {
                ServerPlayer p = ownerP();
                if (p == null) return true;
                if (curTicks % 20 == 1) mob.getNavigation().moveTo(p, 1.1);
                if (mob.distanceToSqr(p) < 9 || curTicks > 200) { res("followed owner"); return true; }
                return false;
            }
            case "wait": return curTicks >= n(a, "ticks", 20);
            case "say": say(s(a, "text")); return true;
            case "mine": return mine(a, lv);
            case "place": return place(a, lv);
            case "attack": return attack(a, lv);
            case "craft": return craft(a, false);
            case "smelt": return craft(a, true);
            default: res("unknown action " + t); return true;
        }
    }

    static BlockPos findBlock(String name, ServerLevel lv) {
        BlockPos o = mob.blockPosition(), best = null;
        double bd = 1e18;
        for (int dx = -24; dx <= 24; dx++) for (int dy = -12; dy <= 12; dy++) for (int dz = -24; dz <= 24; dz++) {
            BlockPos p = o.offset(dx, dy, dz);
            BlockState st = lv.getBlockState(p);
            if (st.isAir()) continue;
            String id = path(st.getBlock());
            if (id.equals(name) || id.endsWith("_" + name)) { double d = o.distSqr(p); if (d < bd) { bd = d; best = p; } }
        }
        return best;
    }

    static boolean matches(Block b, String name) { String id = path(b); return id.equals(name) || id.endsWith("_" + name); }

    static boolean mine(JsonObject a, ServerLevel lv) {
        String name = s(a, "block").replace("minecraft:", "");
        int want = (int) n(a, "count", 1);
        int done = (int) n(a, "_n", 0);
        if (done >= want) { res("mined " + done + " " + name); return true; }
        if (curTicks > 1500) { res("mine timeout, mined " + done + " " + name); return true; }
        BlockPos t = a.has("_pos") ? BlockPos.of(a.get("_pos").getAsLong()) : null;
        if (t != null && !matches(lv.getBlockState(t).getBlock(), name)) { t = null; a.remove("_pos"); a.addProperty("_prog", 0); }
        if (t == null) {
            t = findBlock(name, lv);
            if (t == null) { res("no " + name + " within 24 blocks; mined " + done); return true; }
            a.addProperty("_pos", t.asLong());
        }
        Vec3 c = Vec3.atCenterOf(t);
        if (mob.distanceToSqr(c) > 16) {
            if (curTicks % 20 == 1) mob.getNavigation().moveTo(c.x, t.getY(), c.z, 1.1);
            return false;
        }
        mob.getNavigation().stop();
        mob.getLookControl().setLookAt(c.x, c.y, c.z);
        BlockState st = lv.getBlockState(t);
        float hard = st.getDestroySpeed(lv, t);
        if (hard < 0) { res(name + " is unbreakable"); return true; }
        int prog = (int) n(a, "_prog", 0) + 1;
        a.addProperty("_prog", prog);
        if (prog % 6 == 0) mob.swing(InteractionHand.MAIN_HAND);
        if (prog >= Math.max(6, hard * 25)) {
            for (ItemStack d : Block.getDrops(st, lv, t, lv.getBlockEntity(t), mob, ItemStack.EMPTY))
                add(BuiltInRegistries.ITEM.getKey(d.getItem()).getPath(), d.getCount());
            lv.destroyBlock(t, false, mob);
            a.addProperty("_n", done + 1); a.addProperty("_prog", 0); a.remove("_pos");
        }
        return false;
    }

    static boolean place(JsonObject a, ServerLevel lv) {
        String name = s(a, "block").replace("minecraft:", "");
        BlockPos p = BlockPos.containing(n(a, "x", 0), n(a, "y", 0), n(a, "z", 0));
        Vec3 c = Vec3.atCenterOf(p);
        if (mob.distanceToSqr(c) > 25) {
            if (curTicks % 20 == 1) mob.getNavigation().moveTo(c.x, c.y, c.z, 1.1);
            if (curTicks > 400) { res("place timeout"); return true; }
            return false;
        }
        Block b = BuiltInRegistries.BLOCK.getValue(Identifier.tryParse("minecraft:" + name));
        if (b == null || path(b).equals("air")) { res("unknown block " + name); return true; }
        if (!take(name, 1)) { res("no " + name + " in inventory"); return true; }
        lv.setBlockAndUpdate(p, b.defaultBlockState());
        mob.swing(InteractionHand.MAIN_HAND);
        res("placed " + name);
        return true;
    }

    static boolean attack(JsonObject a, ServerLevel lv) {
        String name = s(a, "target").toLowerCase().replace("minecraft:", "");
        LivingEntity tgt = null; double bd = 1e18;
        for (LivingEntity e : lv.getEntitiesOfClass(LivingEntity.class, mob.getBoundingBox().inflate(40))) {
            if (e == mob || !e.isAlive() || e.getUUID().equals(owner)) continue;
            String id = BuiltInRegistries.ENTITY_TYPE.getKey(e.getType()).getPath();
            if (id.contains(name) || e.getName().getString().equalsIgnoreCase(name)) { double d = mob.distanceToSqr(e); if (d < bd) { bd = d; tgt = e; } }
        }
        if (tgt == null) { res(curTicks == 1 ? "no " + name + " nearby" : "target gone/killed: " + name); return true; }
        if (curTicks > 800) { res("attack timeout"); return true; }
        mob.getLookControl().setLookAt(tgt);
        if (curTicks % 10 == 1) mob.getNavigation().moveTo(tgt, 1.2);
        if (mob.distanceToSqr(tgt) < 12 && curTicks % 12 == 0) {
            tgt.hurtServer(lv, lv.damageSources().mobAttack(mob), 6f);
            mob.swing(InteractionHand.MAIN_HAND);
        }
        return false;
    }

    // small built-in recipe book: item -> {count, ingredient, qty, ingredient, qty ...}
    static final Map<String, Object[]> RECIPES = new HashMap<>();
    static {
        RECIPES.put("planks", new Object[]{4, "log", 1});
        RECIPES.put("stick", new Object[]{4, "planks", 2});
        RECIPES.put("crafting_table", new Object[]{1, "planks", 4});
        RECIPES.put("chest", new Object[]{1, "planks", 8});
        RECIPES.put("furnace", new Object[]{1, "cobblestone", 8});
        RECIPES.put("bucket", new Object[]{1, "iron_ingot", 3});
        for (String[] m : new String[][]{{"wooden", "planks"}, {"stone", "cobblestone"}, {"iron", "iron_ingot"}, {"diamond", "diamond"}}) {
            RECIPES.put(m[0] + "_pickaxe", new Object[]{1, m[1], 3, "stick", 2});
            RECIPES.put(m[0] + "_sword", new Object[]{1, m[1], 2, "stick", 1});
        }
    }
    static final Map<String, String[]> SMELT = Map.of(
        "raw_iron", new String[]{"iron_ingot"}, "raw_gold", new String[]{"gold_ingot"},
        "cobblestone", new String[]{"stone"}, "sand", new String[]{"glass"});

    static boolean craft(JsonObject a, boolean smelt) {
        String item = s(a, "item").replace("minecraft:", "");
        int count = Math.max(1, (int) n(a, "count", 1));
        if (smelt) {
            String[] out = SMELT.get(item);
            if (out == null) { res("can't smelt " + item); return true; }
            int made = 0;
            for (int i = 0; i < count && take(item, 1); i++) { add(out[0], 1); made++; }
            res("smelted " + made + " " + out[0]);
            return true;
        }
        Object[] r = RECIPES.get(item);
        if (r == null) { res("I don't know how to craft " + item + " (owner must teach me)"); return true; }
        int made = 0;
        for (int i = 0; i < count; i++) {
            boolean ok = true;
            for (int j = 1; j < r.length; j += 2) {
                String ing = (String) r[j]; int q = (Integer) r[j + 1];
                if (!has(ing, q)) { ok = false; break; }
            }
            if (!ok) break;
            for (int j = 1; j < r.length; j += 2) take((String) r[j], (Integer) r[j + 1]);
            add(item.equals("planks") ? "oak_planks" : item, (Integer) r[0]);
            made++;
        }
        res(made == count ? "crafted " + made + " " + item : "crafted only " + made + "/" + count + " " + item + " (missing materials)");
        return true;
    }

    static boolean has(String name, int c) {
        for (String k : inv.keySet()) {
            boolean ok = name.equals("planks") ? k.endsWith("_planks") : name.equals("log") ? k.endsWith("_log") : k.equals(name);
            if (ok && inv.get(k) >= c) return true;
        }
        return false;
    }

    // ---------------- win / lose ----------------
    static void onDeath(LivingEntity e, DamageSource src) {
        if (server == null || owner == null) return;
        if (e.getType() == EntityType.ENDER_DRAGON && mob != null) {
            ServerPlayer p = ownerP();
            if (p != null) title(p, "§6🏆 كسبت!", "§aالبوت خلّص ماينكرافت");
            goal = false; queue.clear();
            return;
        }
        if (mob != null && e.getUUID().equals(mob.getUUID())) {
            deaths++; queue.clear(); cur = null; goal = false; inv.clear();
            ServerPlayer p = ownerP();
            if (p == null) return;
            if (deaths >= MAX_DEATHS) {
                title(p, "§c💀 خسرت", "§7البوت مات " + MAX_DEATHS + " مرات ومخلّصش اللعبة");
                mob = null;
            } else {
                p.sendSystemMessage(Component.literal("§cالبوت مات! (" + deaths + "/" + MAX_DEATHS + ") هيرجع تاني..."));
                server.execute(() -> spawn(p));
            }
        }
    }
}
