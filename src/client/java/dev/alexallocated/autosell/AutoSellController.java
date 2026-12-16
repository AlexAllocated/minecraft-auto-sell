package dev.alexallocated.autosell;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.List;

final class AutoSellController {
	private static final int HEARTBEAT_TICKS = 200;

	private final AutoSellStateMachine stateMachine = new AutoSellStateMachine();
	private final AutoSellSettings settings;
	private final AutoSellDebugLog debugLog;
	private SellTransfer transfer;
	private ChestMenu refreshMenu;
	private int batchSize;
	private int batchesSent;
	private long enabledAtNanos;
	private long sessionDeposits;
	private boolean diagnosticInstructionsShown;
	private boolean wasInWorld;
	private int lastOccupiedInventorySlots = -1;
	private String lastScreen = "unobserved";
	private int transferClicksSent;
	private long clientTicks;
	private long transferStartedAtTick = -1;

	AutoSellController(AutoSellSettings settings, AutoSellDebugLog debugLog) {
		this.settings = settings;
		batchSize = settings.batchSize();
		this.debugLog = debugLog;
	}

	void toggle(Minecraft client) {
		boolean enabled = stateMachine.toggle();
		if (enabled) {
			batchSize = settings.batchSize();
			enabledAtNanos = System.nanoTime();
			sessionDeposits = 0;
		}
		clearTransferTracking();
		debugLog.event("manual_toggle", "enabled=" + enabled + " " + fullSnapshot(client));
		if (client.player != null) {
			client.player.sendSystemMessage(Component.translatable(
					enabled ? "message.autosell.enabled" : "message.autosell.disabled"
			));
			if (enabled && !diagnosticInstructionsShown) {
				diagnosticInstructionsShown = true;
				notify(client.player, "message.autosell.diagnostics_hint");
			}
		}
	}

	void reset() {
		debugLog.event(
				"connection_reset",
				"tick=" + clientTicks
						+ " enabled=" + stateMachine.isEnabled()
						+ " phase=" + stateMachine.phase()
						+ " retries=" + stateMachine.retriesUsed()
		);
		stateMachine.reset();
		clearTransferTracking();
		wasInWorld = false;
		lastOccupiedInventorySlots = -1;
		lastScreen = "unobserved";
	}

	void captureDiagnostics(Minecraft client) {
		String absolutePath = debugLog.path().toAbsolutePath().toString();
		boolean saved = debugLog.event(
				"incident_marker",
				"settings=" + quoted(settings.toString()) + " " + fullSnapshot(client)
		);
		if (client.player != null) {
			if (stateMachine.isEnabled() && sessionDeposits > 0) {
				notify(client.player, "message.autosell.rate", sessionDeposits, Math.round(elapsedSeconds()), itemsPerHour());
			}
			if (saved) {
				client.keyboardHandler.setClipboard(absolutePath);
				notify(client.player, "message.autosell.diagnostics_saved", absolutePath);
			} else {
				notify(client.player, "message.autosell.diagnostics_unavailable");
			}
		}
	}

	void tick(Minecraft client) {
		clientTicks++;
		LocalPlayer player = client.player;
		boolean inWorld = player != null && client.level != null;
		boolean matchingScreen = inWorld && isMatchingSellScreen(client);
		List<Boolean> occupiedSlots = inWorld ? mainInventoryOccupancy(player) : List.of();
		boolean inventoryFull = InventoryOccupancy.isFull(occupiedSlots);
		int occupiedInventorySlots = InventoryOccupancy.countOccupied(occupiedSlots);
		String screen = describeScreen(client);
		observeClientState(client, inWorld, occupiedInventorySlots, screen);
		if (matchingScreen && transfer != null) {
			transfer.observe();
		}

		AutoSellStateMachine.Input input = new AutoSellStateMachine.Input(
				inWorld,
				inWorld
						&& client.gui.screen() == null
						&& player.containerMenu == player.inventoryMenu,
				inventoryFull,
				occupiedInventorySlots,
				matchingScreen,
				transfer != null && transfer.hasNext(),
				transfer != null && transfer.deposited() > 0,
				transfer != null && transfer.acknowledged()
		);

		AutoSellStateMachine.Phase previousPhase = stateMachine.phase();
		AutoSellStateMachine.Action action = stateMachine.tick(input, settings);
		if (!inWorld) {
			if (previousPhase != stateMachine.phase()) {
				debugLog.event(
						"phase_changed",
						"tick=" + clientTicks + " from=" + previousPhase + " to=" + stateMachine.phase()
				);
			}
			clearTransferTracking();
			return;
		}
		if (action == AutoSellStateMachine.Action.NONE && previousPhase != stateMachine.phase()) {
			if (previousPhase == AutoSellStateMachine.Phase.WAITING_FOR_CLOSE
					&& stateMachine.phase() == AutoSellStateMachine.Phase.POST_CLOSE_DELAY) {
				sessionDeposits += transfer.deposited();
				debugLog.event("sale_confirmed", fullSnapshot(client));
				clearTransferTracking();
			} else {
				if (previousPhase == AutoSellStateMachine.Phase.WAITING_FOR_REFRESH_CLOSE) {
					refreshMenu = null;
				}
				debugLog.event(
						"phase_changed",
						"from=" + previousPhase + " to=" + stateMachine.phase() + " " + shortSnapshot(client)
				);
			}
		}

		switch (action) {
			case NONE -> {
			}
			case SEND_SELL_COMMAND -> {
				clearTransferTracking();
				sendSellCommand(client, stateMachine.retriesUsed() > 0 ? "retry" : "inventory_full");
			}
			case SEND_SELL_COMMAND_FOR_RESYNC -> {
				clearTransferTracking();
				notify(player, "message.autosell.near_full_resync");
				sendSellCommand(client, "near_full_resync");
			}
			case SEND_STALL_CHECK -> {
				clearTransferTracking();
				sendSellCommand(client, "inventory_watchdog");
			}
			case CLOSE_REFRESH_ONLY -> {
				refreshMenu = ((ContainerScreen) client.gui.screen()).getMenu();
				debugLog.event("refresh_only", fullSnapshot(client));
				player.closeContainer();
			}
			case BEGIN_TRANSFER -> beginTransfer(client, (ContainerScreen) client.gui.screen(), player);
			case SEND_BATCH -> sendBatch(client);
			case BATCH_ACKNOWLEDGED -> debugLog.event("batch_acknowledged", shortSnapshot(client));
			case BATCH_TIMED_OUT -> {
				int previousSize = batchSize;
				batchSize = SellTransfer.reducedBatchSize(batchSize);
				debugLog.event("batch_timeout", "previousBatchSize=" + previousSize + " " + fullSnapshot(client));
				if (batchSize < previousSize) {
					notify(player, "message.autosell.batch_reduced", batchSize);
				}
			}
			case CLOSE_SCREEN -> closeSellScreen(client, player);
			case SCREEN_RETRY_SCHEDULED -> {
				debugLog.event("screen_retry_scheduled", fullSnapshot(client));
				notify(
						player,
						"message.autosell.screen_retry",
						stateMachine.retriesUsed(),
						settings.maxRetries()
				);
			}
			case TRANSFER_RETRY_SCHEDULED -> {
				debugLog.event("transfer_retry_scheduled", fullSnapshot(client));
				clearTransferTracking();
				notify(
						player,
						"message.autosell.transfer_retry",
						stateMachine.retriesUsed(),
						settings.maxRetries()
				);
			}
			case AUTO_DISABLED, REFRESH_LIMIT_REACHED -> {
				debugLog.event(
						"automatic_disable",
						"reason=" + action + " settings=" + quoted(settings.toString()) + " " + fullSnapshot(client)
				);
				clearTransferTracking();
				if (action == AutoSellStateMachine.Action.REFRESH_LIMIT_REACHED) {
					notify(player, "message.autosell.refresh_limit", stateMachine.failedRefreshes());
				} else {
					notify(player, "message.autosell.auto_disabled", settings.maxRetries(), AutoSellDebugLog.RELATIVE_PATH);
				}
			}
		}
	}

	private boolean isMatchingSellScreen(Minecraft client) {
		return client.gui.screen() instanceof ContainerScreen screen
				&& settings.windowTitle().equals(screen.getTitle().getString())
				&& screen.getMenu() == client.player.containerMenu
				&& (refreshMenu == null || screen.getMenu() == refreshMenu)
				&& (transfer == null
						? screen.getMenu().getCarried().isEmpty() && SellTransfer.ready(screen.getMenu())
						: transfer.matches(screen.getMenu()))
				&& client.getConnection() != null;
	}

	private List<Boolean> mainInventoryOccupancy(LocalPlayer player) {
		return player.getInventory().getNonEquipmentItems().stream()
				.map(stack -> !stack.isEmpty())
				.toList();
	}

	private void sendSellCommand(Minecraft client, String reason) {
		if (client.getConnection() != null) {
			debugLog.event("sell_command_sent", "reason=" + reason + " " + fullSnapshot(client));
			client.getConnection().sendCommand("sell");
		} else {
			debugLog.event("sell_command_skipped", "reason=no_connection trigger=" + reason + " " + shortSnapshot(client));
		}
	}

	private void beginTransfer(Minecraft client, ContainerScreen screen, LocalPlayer player) {
		transfer = new SellTransfer(screen.getMenu(), player.getInventory());
		transferClicksSent = 0;
		batchesSent = 0;
		transferStartedAtTick = clientTicks;
		debugLog.event("transfer_begin", fullSnapshot(client));
	}

	private void sendBatch(Minecraft client) {
		List<Integer> batch = transfer.sendBatch(batchSize, client.getConnection()::send);
		transferClicksSent += batch.size();
		batchesSent++;
		debugLog.event("batch_sent", "menuSlots=" + batch + " " + shortSnapshot(client));
	}

	private void closeSellScreen(Minecraft client, LocalPlayer player) {
		debugLog.event("close_requested", fullSnapshot(client));
		if (transfer.deposited() == 0) {
			notify(player, "message.autosell.no_progress");
		}
		if (isMatchingSellScreen(client)) {
			player.closeContainer();
		}
	}

	private void clearTransferTracking() {
		transfer = null;
		refreshMenu = null;
		transferClicksSent = 0;
		batchesSent = 0;
		transferStartedAtTick = -1;
	}

	private double elapsedSeconds() {
		return Math.max(1, (System.nanoTime() - enabledAtNanos) / 1_000_000_000.0);
	}

	private long itemsPerHour() {
		return Math.round(sessionDeposits * 3600.0 / elapsedSeconds());
	}

	private void observeClientState(
			Minecraft client,
			boolean inWorld,
			int occupiedInventorySlots,
			String screen
	) {
		if (!inWorld) {
			if (wasInWorld) {
				debugLog.event(
						"world_left",
						"tick=" + clientTicks
								+ " enabled=" + stateMachine.isEnabled()
								+ " phase=" + stateMachine.phase()
								+ " lastOccupied=" + lastOccupiedInventorySlots
								+ " lastScreen=" + quoted(lastScreen)
				);
			}
			wasInWorld = false;
			lastOccupiedInventorySlots = -1;
			lastScreen = screen;
			return;
		}

		if (!wasInWorld) {
			wasInWorld = true;
			debugLog.event("world_joined", fullSnapshot(client));
		}

		if (!screen.equals(lastScreen)) {
			debugLog.event(
					"screen_changed",
					"from=" + quoted(lastScreen) + " to=" + quoted(screen) + " " + shortSnapshot(client)
			);
			lastScreen = screen;
		}

		if (occupiedInventorySlots != lastOccupiedInventorySlots
				&& (occupiedInventorySlots >= InventoryOccupancy.MAIN_INVENTORY_SIZE - 2
				|| lastOccupiedInventorySlots >= InventoryOccupancy.MAIN_INVENTORY_SIZE - 2)) {
			debugLog.event(
					"inventory_boundary_changed",
					"from=" + lastOccupiedInventorySlots
							+ " to=" + occupiedInventorySlots
							+ " " + fullSnapshot(client)
			);
		}
		lastOccupiedInventorySlots = occupiedInventorySlots;

		if (stateMachine.isEnabled() && clientTicks % HEARTBEAT_TICKS == 0) {
			debugLog.event("heartbeat", fullSnapshot(client));
		}
	}

	private String fullSnapshot(Minecraft client) {
		LocalPlayer player = client.player;
		if (player == null || client.level == null) {
			return shortSnapshot(client) + " inventory=unavailable menuContents=unavailable";
		}

		return shortSnapshot(client)
				+ " inventory=" + describeInventory(player)
				+ " menuContents=" + describeMenuContents(player);
	}

	private String shortSnapshot(Minecraft client) {
		LocalPlayer player = client.player;
		if (player == null || client.level == null) {
			return "tick=" + clientTicks
					+ " inWorld=false"
					+ " enabled=" + stateMachine.isEnabled()
					+ " phase=" + stateMachine.phase()
					+ " screen=" + quoted(describeScreen(client));
		}

		int occupiedSlots = InventoryOccupancy.countOccupied(mainInventoryOccupancy(player));
		boolean normalGameplay = client.gui.screen() == null && player.containerMenu == player.inventoryMenu;
		return "tick=" + clientTicks
				+ " inWorld=true"
				+ " enabled=" + stateMachine.isEnabled()
				+ " armed=" + stateMachine.isArmed()
				+ " phase=" + stateMachine.phase()
				+ " ticksRemaining=" + stateMachine.ticksRemaining()
				+ " nearFullTicks=" + stateMachine.nearFullTicks()
				+ " monitoringTicks=" + stateMachine.monitoringTicks()
				+ " failedRefreshes=" + stateMachine.failedRefreshes()
				+ " retriesUsed=" + stateMachine.retriesUsed()
				+ " occupied=" + occupiedSlots + "/" + InventoryOccupancy.MAIN_INVENTORY_SIZE
				+ " normalGameplay=" + normalGameplay
				+ " screen=" + quoted(describeScreen(client))
				+ " menuClass=" + player.containerMenu.getClass().getSimpleName()
				+ " containerId=" + player.containerMenu.containerId
				+ " stateId=" + player.containerMenu.getStateId()
				+ " menuSlotCount=" + player.containerMenu.slots.size()
				+ " carried=" + describeStack(player.containerMenu.getCarried())
				+ " queueSize=" + (transfer == null ? 0 : transfer.remaining())
				+ " batchSize=" + batchSize
				+ " batchesSent=" + batchesSent
				+ " clicksSent=" + transferClicksSent
				+ " deposited=" + (transfer == null ? 0 : transfer.deposited())
				+ " expectedDeposits=" + (transfer == null ? 0 : transfer.expectedDeposits())
				+ " sessionDeposits=" + sessionDeposits
				+ " estimatedItemsPerHour=" + itemsPerHour()
				+ " transferTicks=" + transferDurationTicks();
	}

	private String describeInventory(LocalPlayer player) {
		StringBuilder description = new StringBuilder("[");
		List<ItemStack> stacks = player.getInventory().getNonEquipmentItems();
		for (int inventorySlot = 0; inventorySlot < stacks.size(); inventorySlot++) {
			if (inventorySlot > 0) {
				description.append(',');
			}
			description.append(inventorySlot).append('=').append(describeStack(stacks.get(inventorySlot)));
		}
		return description.append(']').toString();
	}

	private String describeMenuContents(LocalPlayer player) {
		StringBuilder description = new StringBuilder("[");
		AbstractContainerMenu menu = player.containerMenu;
		for (int menuSlot = 0; menuSlot < menu.slots.size(); menuSlot++) {
			if (menuSlot > 0) {
				description.append(',');
			}
			Slot slot = menu.slots.get(menuSlot);
			description.append(menuSlot)
					.append(slot.container == player.getInventory() ? "=inventory:" : "=container:")
					.append(slot.getContainerSlot())
					.append(':')
					.append(describeStack(slot.getItem()));
		}
		return description.append(']').toString();
	}

	private String describeScreen(Minecraft client) {
		Screen screen = client.gui.screen();
		if (screen == null) {
			return "none";
		}
		return screen.getClass().getSimpleName() + ':' + screen.getTitle().getString();
	}

	private String describeStack(ItemStack stack) {
		if (stack.isEmpty()) {
			return "empty";
		}

		return BuiltInRegistries.ITEM.getKey(stack.getItem())
				+ "x" + stack.getCount()
				+ "#" + Integer.toUnsignedString(stack.getComponentsPatch().hashCode(), 16);
	}

	private long transferDurationTicks() {
		return transferStartedAtTick < 0 ? -1 : clientTicks - transferStartedAtTick;
	}

	private String quoted(String value) {
		return '"' + String.valueOf(value).replace("\\", "\\\\").replace("\"", "\\\"") + '"';
	}

	private void notify(LocalPlayer player, String translationKey, Object... arguments) {
		player.sendSystemMessage(Component.translatable(translationKey, arguments));
	}
}
