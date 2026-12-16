package dev.alexallocated.autosell;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

public final class AutoSellClient implements ClientModInitializer {
	private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
			Identifier.fromNamespaceAndPath("autosell", "main")
	);

	private KeyMapping toggleKey;
	private KeyMapping diagnosticsKey;
	private AutoSellController controller;
	private AutoSellDebugLog debugLog;

	@Override
	public void onInitializeClient() {
		AutoSellSettings settings = AutoSellConfigStore.load(
				FabricLoader.getInstance().getConfigDir().resolve("autosell.json")
		);
		debugLog = AutoSellDebugLog.create(settings);
		controller = new AutoSellController(settings, debugLog);
		toggleKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.autosell.toggle",
				InputConstants.Type.KEYSYM,
				InputConstants.KEY_F6,
				CATEGORY
		));
		diagnosticsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
				"key.autosell.capture_diagnostics",
				InputConstants.Type.KEYSYM,
				InputConstants.KEY_F7,
				CATEGORY
		));

		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			while (toggleKey.consumeClick()) {
				controller.toggle(client);
			}
			while (diagnosticsKey.consumeClick()) {
				controller.captureDiagnostics(client);
			}
			controller.tick(client);
		});

		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> controller.reset());
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> debugLog.close());
	}
}
