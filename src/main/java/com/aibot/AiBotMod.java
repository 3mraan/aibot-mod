package com.aibot;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.Commands;

import java.nio.file.Path;

public class AiBotMod implements ModInitializer {
    public static final Path DIR = FabricLoader.getInstance().getConfigDir().resolve("aibot");

    @Override
    public void onInitialize() {
        Cfg.load();
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, env) -> dispatcher.register(
            Commands.literal("aibot")
                .then(Commands.literal("spawn").executes(c -> { Bot.newGame(c.getSource().getPlayerOrException()); return 1; }))
                .then(Commands.literal("stop").executes(c -> { Bot.stop(); return 1; }))
                .then(Commands.literal("forget").executes(c -> { Bot.forget(); return 1; }))
                .then(Commands.literal("say").then(Commands.argument("text", StringArgumentType.greedyString())
                    .executes(c -> { Bot.hear(c.getSource().getPlayerOrException(), StringArgumentType.getString(c, "text")); return 1; })))
        ));
        // chat: write "bot ..." or "بوت ..." in normal chat
        ServerMessageEvents.CHAT_MESSAGE.register((msg, sender, params) -> {
            String t = msg.signedContent();
            if (t.toLowerCase().startsWith("bot ") || t.startsWith("بوت ")) Bot.hear(sender, t.substring(4));
        });
        ServerTickEvents.END_SERVER_TICK.register(Bot::tick);
        ServerLivingEntityEvents.AFTER_DEATH.register(Bot::onDeath);
    }
}
