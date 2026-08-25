package dev.alexallocated.autosell;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.HashedStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

final class AutoSellController {
	private final AutoSellStateMachine stateMachine = new AutoSellStateMachine();
	private final AutoSellSettings settings;
	private final Deque<Integer> transferQueue = new ArrayDeque<>();
	private boolean transferMadeProgress;
	private int containerItemCountAtStart = -1;
	private Integer pendingMenuSlot;
	private int pendingContainerId = -1;
	private int pendingStateId = -1;
	private int pendingItemCount = -1;

	AutoSellController(AutoSellSettings settings) {
		this.settings = settings;
	}

	void toggle(Minecraft client) {
		boolean enabled = stateMachine.toggle();
		clearTransferTracking();
		if (client.player != null) {
			client.player.sendSystemMessage(Component.translatable(
					enabled ? "message.autosell.enabled" : "message.autosell.disabled"
			));
		}
	}

	void reset() {
		stateMachine.reset();
		clearTransferTracking();
	}

	void tick(Minecraft client) {
		LocalPlayer player = client.player;
		boolean inWorld = player != null && client.level != null;
		boolean matchingScreen = inWorld && isMatchingSellScreen(client);
		List<Boolean> occupiedSlots = inWorld ? mainInventoryOccupancy(player) : List.of();
		boolean inventoryFull = InventoryOccupancy.isFull(occupiedSlots);
		int occupiedInventorySlots = InventoryOccupancy.countOccupied(occupiedSlots);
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

		AutoSellStateMachine.Action action = stateMachine.tick(input, settings);
		if (!inWorld) {
			clearTransferTracking();
			return;
		}

		switch (action) {
			case NONE -> {
			}
			case SEND_SELL_COMMAND -> {
				clearTransferTracking();
				sendSellCommand(client);
			}
			case SEND_SELL_COMMAND_FOR_RESYNC -> {
				clearTransferTracking();
				notify(player, "message.autosell.near_full_resync");
				sendSellCommand(client);
			}
			case BEGIN_TRANSFER -> beginTransfer(player);
			case MOVE_NEXT_SLOT -> moveNextSlot(client, player);
			case CLICK_ACKNOWLEDGED -> acknowledgePendingClick(player);
			case RETRY_PENDING_SLOT -> {
				retryPendingSlot(client, player);
				notify(player, "message.autosell.click_retry", stateMachine.retriesUsed(), settings.maxRetries());
			}
			case CLOSE_SCREEN -> closeSellScreen(client, player);
			case SCREEN_RETRY_SCHEDULED -> notify(
					player,
					"message.autosell.screen_retry",
					stateMachine.retriesUsed(),
					settings.maxRetries()
			);
			case TRANSFER_RETRY_SCHEDULED -> {
				clearTransferTracking();
				notify(
						player,
						"message.autosell.transfer_retry",
						stateMachine.retriesUsed(),
						settings.maxRetries()
				);
			}
			case AUTO_DISABLED -> {
				clearTransferTracking();
				notify(player, "message.autosell.auto_disabled", settings.maxRetries());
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

	private void sendSellCommand(Minecraft client) {
		if (client.getConnection() != null) {
			client.getConnection().sendCommand("sell");
		}
	}

	private void beginTransfer(LocalPlayer player) {
		transferQueue.clear();
		transferMadeProgress = false;
		clearPendingClick();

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
			return;
		}

		sendQuickMovePacket(client, player, menuSlot);
	}

	private void retryPendingSlot(Minecraft client, LocalPlayer player) {
		Integer menuSlot = pendingMenuSlot;
		if (menuSlot == null) {
			return;
		}

		sendQuickMovePacket(client, player, menuSlot);
	}

	private void sendQuickMovePacket(Minecraft client, LocalPlayer player, int menuSlot) {
		clearPendingClick();
		ClientPacketListener connection = client.getConnection();
		if (connection == null) {
			return;
		}

		AbstractContainerMenu menu = player.containerMenu;
		if (menuSlot < 0 || menuSlot >= menu.slots.size()) {
			return;
		}

		Slot slot = menu.slots.get(menuSlot);
		if (isMainInventorySlot(slot, player) && slot.hasItem()) {
			pendingMenuSlot = menuSlot;
			pendingContainerId = menu.containerId;
			pendingStateId = menu.getStateId();
			pendingItemCount = slot.getItem().getCount();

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
		}
	}

	private boolean isPendingClickAcknowledged(LocalPlayer player, boolean matchingScreen) {
		return pendingMenuSlot == null
				|| (matchingScreen
				&& player.containerMenu.containerId == pendingContainerId
				&& player.containerMenu.getStateId() != pendingStateId);
	}

	private void acknowledgePendingClick(LocalPlayer player) {
		if (pendingMenuSlot != null
				&& player.containerMenu.containerId == pendingContainerId
				&& pendingMenuSlot >= 0
				&& pendingMenuSlot < player.containerMenu.slots.size()) {
			Slot slot = player.containerMenu.slots.get(pendingMenuSlot);
			if (!slot.hasItem() || slot.getItem().getCount() < pendingItemCount) {
				transferMadeProgress = true;
			}
		}

		observeContainerProgress(player);
		clearPendingClick();
	}

	private void closeSellScreen(Minecraft client, LocalPlayer player) {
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

		if (countContainerItems(player.containerMenu, player) > containerItemCountAtStart) {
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
		clearPendingClick();
	}

	private void clearPendingClick() {
		pendingMenuSlot = null;
		pendingContainerId = -1;
		pendingStateId = -1;
		pendingItemCount = -1;
	}

	private void notify(LocalPlayer player, String translationKey, Object... arguments) {
		player.sendSystemMessage(Component.translatable(translationKey, arguments));
	}
}
