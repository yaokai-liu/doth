package loi.doth;

import net.fabricmc.api.ModInitializer;

import loi.doth.world.engine.generation.config.*;
import loi.doth.world.engine.generation.config.HistoryConfigManager.ValidationResult;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerLoginConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.Identifier;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.List;

public class Doth implements ModInitializer {
	public static final String MOD_ID = "doth";

	// This logger is used to write text to the console and the log file.
	// It is considered best practice to use your mod id as the logger's name.
	// That way, it's clear which mod wrote info, warnings, and errors.
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		// This code runs as soon as Minecraft is in a mod-load-ready state.
		// However, some things (like resources) may still be uninitialized.
		// Proceed with mild caution.

        FabricLoader loader = FabricLoader.getInstance();
        String sources = loader.getModContainer(MOD_ID)
                .flatMap(container -> container.getMetadata().getContact().get("sources"))
                .orElseThrow(() -> new IllegalStateException("Missing 'contact.sources' in fabric.mod.json"));

        HistoryConfigManager.configure(loader.getConfigDir(), sources);

        HistoryConfigManager.registerAll(
                GeographyGenConfig.SPEC,
                CultureGenConfig.SPEC,
                PolityGenConfig.SPEC,
                FigureGenConfig.SPEC,
                DungeonGenConfig.SPEC,
                EconomyGenConfig.SPEC,
                WorldSpaceConfig.SPEC
        );

        ServerLoginConnectionEvents.QUERY_START.register((handler, server, sender, synchronizer) -> {
            List<ValidationResult> failures = HistoryConfigManager.validateAllFailures();
            if (!failures.isEmpty()) {
                handler.disconnect(buildDisconnectText(failures));
            }
        });

        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            List<ValidationResult> failures = HistoryConfigManager.validateAllFailures();
            if (!failures.isEmpty()) {
                for (ValidationResult failure : failures) {
                    LOGGER.error("Invalid history config:\n{}", failure.toPlainMessage());
                }
                if (server.isDedicatedServer()) {
                    server.halt(false);
                }
            }
        });
	}

    private static Component buildDisconnectText(List<ValidationResult> results) {
        ValidationResult result = results.getFirst();
        return Component.translatable("doth.config.error.title")
                .withStyle(ChatFormatting.RED, ChatFormatting.BOLD)
                .append("\n\n")
                .append(Component.translatable("doth.config.error.path", result.configPath().toString())
                        .withStyle(ChatFormatting.GRAY))
                .append("\n")
                .append(Component.translatable("doth.config.error.reason", result.detail())
                        .withStyle(ChatFormatting.YELLOW))
                .append("\n\n")
                .append(Component.translatable("doth.config.error.download", result.downloadUrl())
                        .withStyle(ChatFormatting.AQUA));
    }

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
