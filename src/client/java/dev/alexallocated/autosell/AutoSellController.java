package dev.alexallocated.autosell;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.HashedStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

final class AutoSellController {
	private static final int HEARTBEAT_TICKS = 200;

	private final AutoSellStateMachine stateMachine = new AutoSellStateMachine();
	private final AutoSellSettings settings;
	private final AutoSellDebugLog debugLog;
	private final Deque<Integer> transferQueue = new ArrayDeque<>();
	private boolean transferMadeProgress;
	private boolean diagnosticInstructionsShown;
	private boolean wasInWorld;
	private int containerItemCountAtStart = -1;
	private int lastOccupiedInventorySlots = -1;
	private String lastScreen = "unobserved";
	private Integer pendingMenuSlot;
	private int pendingContainerId = -1;
	private int pendingStateId = -1;
	private int pendingItemCount = -1;
	private int transferClicksSent;
	private int transferAcknowledgements;
	private int transferClickRetries;
	private long clientTicks;
	private long transferStartedAtTick = -1;

	AutoSellController(AutoSellSettings settings, AutoSellDebugLog debugLog) {
		this.settings = settings;
		this.debugLog = debugLog;
	}

	void toggle(Minecraft client) {
		boolean enabled = stateMachine.toggle();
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
		if (matchingScreen) {
			observeContainerProgress(player);
		}

		AutoSellStateMachine.Input input = new AutoSellStateMachine.Input(
				inWorld,
				inWorld
						&& client.gui.screen() == null
						&& player.containerMenu == player.inventoryMenu,
				inventoryFull,
				occupiedInventorySlots,
				matchingScreen,
				!transferQueue.isEmpty(),
				transferMadeProgress,
				inWorld && isPendingClickAcknowledged(player, matchingScreen)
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
				debugLog.event("sale_confirmed", fullSnapshot(client));
			} else {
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
				sendSellCommand(client, "inventory_full");
			}
			case SEND_SELL_COMMAND_FOR_RESYNC -> {
				clearTransferTracking();
				notify(player, "message.autosell.near_full_resync");
				sendSellCommand(client, "near_full_resync");
			}
			case BEGIN_TRANSFER -> beginTransfer(client, player);
			case MOVE_NEXT_SLOT -> moveNextSlot(client, player);
			case CLICK_ACKNOWLEDGED -> acknowledgePendingClick(player);
			case RETRY_PENDING_SLOT -> {
				retryPendingSlot(client, player);
				debugLog.event("click_retry", shortSnapshot(client));
				notify(player, "message.autosell.click_retry", stateMachine.retriesUsed(), settings.maxRetries());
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
			case AUTO_DISABLED -> {
				debugLog.event(
						"automatic_disable",
						"settings=" + quoted(settings.toString()) + " " + fullSnapshot(client)
				);
				clearTransferTracking();
				notify(
						player,
						"message.autosell.auto_disabled",
						settings.maxRetries(),
						AutoSellDebugLog.RELATIVE_PATH
				);
			}
		}
	}

	private boolean isMatchingSellScreen(Minecraft client) {
		return client.gui.screen() instanceof ContainerScreen screen
				&& settings.windowTitle().equals(screen.getTitle().getString());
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

	private void beginTransfer(Minecraft client, LocalPlayer player) {
		transferQueue.clear();
		transferMadeProgress = false;
		clearPendingClick();
		transferClicksSent = 0;
		transferAcknowledgements = 0;
		transferClickRetries = 0;
		transferStartedAtTick = clientTicks;

		AbstractContainerMenu menu = player.containerMenu;
		containerItemCountAtStart = countContainerItems(menu, player);
		int availableSellSlots = (int) menu.slots.stream()
				.filter(slot -> slot.container != player.getInventory())
				.filter(slot -> !slot.hasItem())
				.count();
		List<TransferSlotSelector.SlotView> slots = new ArrayList<>();
		for (int menuSlot = 0; menuSlot < menu.slots.size(); menuSlot++) {
			Slot slot = menu.slots.get(menuSlot);
			slots.add(new TransferSlotSelector.SlotView(
					menuSlot,
					slot.container == player.getInventory(),
					slot.getContainerSlot(),
					slot.hasItem()
			));
		}

		transferQueue.addAll(TransferSlotSelector.selectMainInventorySlots(slots, availableSellSlots));
		debugLog.event(
				"transfer_begin",
				"availableSellSlots=" + availableSellSlots
						+ " queuedSlots=" + transferQueue
						+ " containerItemsAtStart=" + containerItemCountAtStart
						+ " " + fullSnapshot(client)
		);
	}

	private boolean isMainInventorySlot(Slot slot, LocalPlayer player) {
		int inventorySlot = slot.getContainerSlot();
		return slot.container == player.getInventory()
				&& inventorySlot >= 0
				&& inventorySlot < InventoryOccupancy.MAIN_INVENTORY_SIZE;
	}

	private void moveNextSlot(Minecraft client, LocalPlayer player) {
		Integer menuSlot = transferQueue.pollFirst();
		if (menuSlot == null) {
			debugLog.event("click_skipped", "reason=queue_empty " + shortSnapshot(client));
			return;
		}

		sendQuickMovePacket(client, player, menuSlot, false);
	}

	private void retryPendingSlot(Minecraft client, LocalPlayer player) {
		Integer menuSlot = pendingMenuSlot;
		if (menuSlot == null) {
			debugLog.event("click_retry_skipped", "reason=no_pending_slot " + shortSnapshot(client));
			return;
		}

		sendQuickMovePacket(client, player, menuSlot, true);
	}

	private void sendQuickMovePacket(Minecraft client, LocalPlayer player, int menuSlot, boolean retry) {
		clearPendingClick();
		ClientPacketListener connection = client.getConnection();
		if (connection == null) {
			debugLog.event("click_skipped", "reason=no_connection menuSlot=" + menuSlot + " retry=" + retry);
			return;
		}

		AbstractContainerMenu menu = player.containerMenu;
		if (menuSlot < 0 || menuSlot >= menu.slots.size()) {
			debugLog.event(
					"click_skipped",
					"reason=invalid_menu_slot menuSlot=" + menuSlot + " menuSize=" + menu.slots.size() + " retry=" + retry
			);
			return;
		}

		Slot slot = menu.slots.get(menuSlot);
		if (isMainInventorySlot(slot, player) && slot.hasItem()) {
			pendingMenuSlot = menuSlot;
			pendingContainerId = menu.containerId;
			pendingStateId = menu.getStateId();
			pendingItemCount = slot.getItem().getCount();
			transferClicksSent++;
			if (retry) {
				transferClickRetries++;
			}
			debugLog.event(
					"click_sent",
					"tick=" + clientTicks
							+ " retry=" + retry
							+ " clickNumber=" + transferClicksSent
							+ " menuSlot=" + menuSlot
							+ " inventorySlot=" + slot.getContainerSlot()
							+ " item=" + describeStack(slot.getItem())
							+ " containerId=" + pendingContainerId
							+ " stateId=" + pendingStateId
							+ " queueRemaining=" + transferQueue.size()
			);

			// Do not apply the click optimistically. Waiting for the server's state update
			// prevents late corrections for a closed menu from creating ghost inventory slots.
			connection.send(new ServerboundContainerClickPacket(
					menu.containerId,
					menu.getStateId(),
					(short) menuSlot,
					(byte) 0,
					ContainerInput.QUICK_MOVE,
					new Int2ObjectOpenHashMap<>(),
					HashedStack.create(menu.getCarried(), connection.decoratedHashOpsGenenerator())
			));
		} else {
			debugLog.event(
					"click_skipped",
					"reason=slot_not_movable menuSlot=" + menuSlot
							+ " inventorySlot=" + slot.getContainerSlot()
							+ " playerInventory=" + (slot.container == player.getInventory())
							+ " item=" + describeStack(slot.getItem())
							+ " retry=" + retry
			);
		}
	}

	private boolean isPendingClickAcknowledged(LocalPlayer player, boolean matchingScreen) {
		return pendingMenuSlot == null
				|| (matchingScreen
				&& player.containerMenu.containerId == pendingContainerId
				&& player.containerMenu.getStateId() != pendingStateId);
	}

	private void acknowledgePendingClick(LocalPlayer player) {
		String result = "pending=none";
		if (pendingMenuSlot != null
				&& player.containerMenu.containerId == pendingContainerId
				&& pendingMenuSlot >= 0
				&& pendingMenuSlot < player.containerMenu.slots.size()) {
			Slot slot = player.containerMenu.slots.get(pendingMenuSlot);
			boolean itemCountDecreased = !slot.hasItem() || slot.getItem().getCount() < pendingItemCount;
			if (itemCountDecreased) {
				transferMadeProgress = true;
			}
			result = "menuSlot=" + pendingMenuSlot
					+ " inventorySlot=" + slot.getContainerSlot()
					+ " itemBeforeCount=" + pendingItemCount
					+ " itemAfter=" + describeStack(slot.getItem())
					+ " itemCountDecreased=" + itemCountDecreased
					+ " containerId=" + player.containerMenu.containerId
					+ " stateIdBefore=" + pendingStateId
					+ " stateIdAfter=" + player.containerMenu.getStateId();
		} else if (pendingMenuSlot != null) {
			result = "pendingMenuSlot=" + pendingMenuSlot
					+ " pendingContainerId=" + pendingContainerId
					+ " currentContainerId=" + player.containerMenu.containerId
					+ " pendingStateId=" + pendingStateId
					+ " currentStateId=" + player.containerMenu.getStateId()
					+ " validSlot=" + (pendingMenuSlot >= 0 && pendingMenuSlot < player.containerMenu.slots.size());
		}

		observeContainerProgress(player);
		transferAcknowledgements++;
		debugLog.event(
				"click_acknowledged",
				"tick=" + clientTicks
						+ " " + result
						+ " acknowledgementNumber=" + transferAcknowledgements
						+ " queueRemaining=" + transferQueue.size()
						+ " transferMadeProgress=" + transferMadeProgress
		);
		clearPendingClick();
	}

	private void closeSellScreen(Minecraft client, LocalPlayer player) {
		debugLog.event(
				"close_requested",
				"transferMadeProgress=" + transferMadeProgress
						+ " clicksSent=" + transferClicksSent
						+ " acknowledgements=" + transferAcknowledgements
						+ " clickRetries=" + transferClickRetries
						+ " transferTicks=" + transferDurationTicks()
						+ " " + fullSnapshot(client)
		);
		transferQueue.clear();
		clearPendingClick();
		if (!transferMadeProgress) {
			notify(player, "message.autosell.no_progress");
		}

		if (client.gui.screen() instanceof ContainerScreen screen
				&& settings.windowTitle().equals(screen.getTitle().getString())) {
			player.closeContainer();
		}

		containerItemCountAtStart = -1;
	}

	private void observeContainerProgress(LocalPlayer player) {
		if (containerItemCountAtStart < 0) {
			return;
		}

		int currentContainerItemCount = countContainerItems(player.containerMenu, player);
		if (currentContainerItemCount > containerItemCountAtStart && !transferMadeProgress) {
			transferMadeProgress = true;
			debugLog.event(
					"transfer_progress_observed",
					"tick=" + clientTicks
							+ " containerItemsAtStart=" + containerItemCountAtStart
							+ " currentContainerItems=" + currentContainerItemCount
							+ " containerId=" + player.containerMenu.containerId
							+ " stateId=" + player.containerMenu.getStateId()
			);
		} else if (currentContainerItemCount > containerItemCountAtStart) {
			transferMadeProgress = true;
		}
	}

	private int countContainerItems(AbstractContainerMenu menu, LocalPlayer player) {
		return menu.slots.stream()
				.filter(slot -> slot.container != player.getInventory())
				.mapToInt(slot -> slot.getItem().getCount())
				.sum();
	}

	private void clearTransferTracking() {
		transferQueue.clear();
		transferMadeProgress = false;
		containerItemCountAtStart = -1;
		transferClicksSent = 0;
		transferAcknowledgements = 0;
		transferClickRetries = 0;
		transferStartedAtTick = -1;
		clearPendingClick();
	}

	private void clearPendingClick() {
		pendingMenuSlot = null;
		pendingContainerId = -1;
		pendingStateId = -1;
		pendingItemCount = -1;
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
				+ " retriesUsed=" + stateMachine.retriesUsed()
				+ " occupied=" + occupiedSlots + "/" + InventoryOccupancy.MAIN_INVENTORY_SIZE
				+ " normalGameplay=" + normalGameplay
				+ " screen=" + quoted(describeScreen(client))
				+ " menuClass=" + player.containerMenu.getClass().getSimpleName()
				+ " containerId=" + player.containerMenu.containerId
				+ " stateId=" + player.containerMenu.getStateId()
				+ " menuSlotCount=" + player.containerMenu.slots.size()
				+ " carried=" + describeStack(player.containerMenu.getCarried())
				+ " queueSize=" + transferQueue.size()
				+ " pendingMenuSlot=" + String.valueOf(pendingMenuSlot)
				+ " pendingContainerId=" + pendingContainerId
				+ " pendingStateId=" + pendingStateId
				+ " pendingItemCount=" + pendingItemCount
				+ " transferMadeProgress=" + transferMadeProgress
				+ " clicksSent=" + transferClicksSent
				+ " acknowledgements=" + transferAcknowledgements
				+ " clickRetries=" + transferClickRetries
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
