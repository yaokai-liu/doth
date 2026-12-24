package loi.doth.client;

import loi.doth.world.engine.generation.config.HistoryConfigManager;
import loi.doth.world.engine.generation.config.HistoryConfigManager.ValidationResult;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.network.chat.Component;
import loi.doth.network.SyncWorldSpacePayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

import java.util.List;
import java.util.stream.Collectors;

public class DothClient implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		// This entrypoint is suitable for setting up client-specific logic, such as rendering.
        ScreenEvents.AFTER_INIT.register((client, screen, scaledWidth, scaledHeight) -> {
            if (screen instanceof CreateWorldScreen) {
                List<ValidationResult> result = HistoryConfigManager.validateAllFailures();
                if (!result.isEmpty()) {
                    client.execute(() -> client.gui.setScreen(new MissingGeoConfigScreen(screen, result)));
                }
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(SyncWorldSpacePayload.TYPE, (payload, context) -> {
            var snapshot = payload.snapshot();
            Runnable apply = () -> ClientWorldSpaceCache.update(snapshot);
            scheduleOnClient(context.client(), apply);
        });

        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                ClientWorldSpaceCache.clear()
        );
	}

    @SuppressWarnings("resources")
    private static void scheduleOnClient(Minecraft client, Runnable task) {
        client.execute(task);
    }

    private static final class MissingGeoConfigScreen extends Screen {
        private final Screen fallbackParent;
        private final List<ValidationResult> failures;

        private MissingGeoConfigScreen(Screen fallbackParent, List<ValidationResult> failures) {
            super(Component.translatable("doth.config.error.title"));
            this.fallbackParent = fallbackParent;
            this.failures = List.copyOf(failures);
        }

        @Override
        protected void init() {
            int centerX = this.width / 2;
            int buttonY = this.height / 2 + 24;

            String downloadUrls = this.failures.stream()
                    .map(ValidationResult::downloadUrl)
                    .distinct()
                    .collect(Collectors.joining("\n"));
            String configDir = this.failures.getFirst().configPath().getParent().toString();

            addRenderableWidget(Button.builder(
                    Component.translatable("doth.config.error.button.copy_url"),
                    btn -> {
                        Minecraft.getInstance().keyboardHandler.setClipboard(downloadUrls);
                        btn.setMessage(Component.translatable("doth.config.error.button.copied"));
                    }
            ).bounds(centerX - 155, buttonY, 150, 20).build());

            addRenderableWidget(Button.builder(
                    Component.translatable("doth.config.error.button.copy_dir"),
                    btn -> {
                        Minecraft.getInstance().keyboardHandler.setClipboard(configDir);
                        btn.setMessage(Component.translatable("doth.config.error.button.copied"));
                    }
            ).bounds(centerX + 5, buttonY, 150, 20).build());

            addRenderableWidget(Button.builder(
                    Component.translatable("gui.back"),
                    btn -> Minecraft.getInstance().gui.setScreen(null)
            ).bounds(centerX - 75, buttonY + 28, 150, 20).build());
        }
    }
}