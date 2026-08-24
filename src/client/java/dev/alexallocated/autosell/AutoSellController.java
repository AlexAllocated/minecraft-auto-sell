package dev.alexallocated.autosell;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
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
		boolean inventoryFull = inWorld && isMainInventoryFull(player);
		if (matchingScreen) {
			observeContainerProgress(player);
		}

		AutoSellStateMachine.Input input = new AutoSellStateMachine.Input(
				inWorld,
				inWorld && client.gui.screen() == null,
				inventoryFull,
				matchingScreen,
				!transferQueue.isEmpty(),
				transferMadeProgress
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
			case BEGIN_TRANSFER -> beginTransfer(player);
			case MOVE_NEXT_SLOT -> moveNextSlot(client, player);
			case CLOSE_SCREEN -> closeSellScreen(client, player);
			case SCREEN_TIMEOUT -> notify(player, "message.autosell.timeout");
			case SCREEN_RETRY_SCHEDULED -> notify(player, "message.autosell.retry_scheduled");
			case TRANSFER_INTERRUPTED -> {
				clearTransferTracking();
				notify(player, "message.autosell.interrupted");
			}
		}
	}

	private boolean isMatchingSellScreen(Minecraft client) {
		return client.gui.screen() instanceof ContainerScreen screen
				&& settings.windowTitle().equals(screen.getTitle().getString());
	}

	private boolean isMainInventoryFull(LocalPlayer player) {
		List<Boolean> occupied = player.getInventory().getNonEquipmentItems().stream()
				.map(stack -> !stack.isEmpty())
				.toList();
		return InventoryOccupancy.isFull(occupied);
	}

	private void sendSellCommand(Minecraft client) {
		if (client.getConnection() != null) {
			client.getConnection().sendCommand("sell");
		}
	}

	private void beginTransfer(LocalPlayer player) {
		transferQueue.clear();
		transferMadeProgress = false;

		AbstractContainerMenu menu = player.containerMenu;
		containerItemCountAtStart = countContainerItems(menu, player);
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

		transferQueue.addAll(TransferSlotSelector.selectMainInventorySlots(slots));
	}

	private boolean isMainInventorySlot(Slot slot, LocalPlayer player) {
		int inventorySlot = slot.getContainerSlot();
		return slot.container == player.getInventory()
				&& inventorySlot >= 0
				&& inventorySlot < InventoryOccupancy.MAIN_INVENTORY_SIZE;
	}

	private void moveNextSlot(Minecraft client, LocalPlayer player) {
		Integer menuSlot = transferQueue.pollFirst();
		if (menuSlot == null || client.gameMode == null) {
			return;
		}

		AbstractContainerMenu menu = player.containerMenu;
		if (menuSlot >= menu.slots.size()) {
			return;
		}

		Slot slot = menu.slots.get(menuSlot);
		if (isMainInventorySlot(slot, player) && slot.hasItem()) {
			int countBefore = slot.getItem().getCount();
			client.gameMode.handleContainerInput(
					menu.containerId,
					menuSlot,
					0,
					ContainerInput.QUICK_MOVE,
					player
			);

			Slot updatedSlot = menu.slots.get(menuSlot);
			if (!updatedSlot.hasItem() || updatedSlot.getItem().getCount() < countBefore) {
				transferMadeProgress = true;
			}
		}
	}

	private void closeSellScreen(Minecraft client, LocalPlayer player) {
		transferQueue.clear();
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
	}

	private void notify(LocalPlayer player, String translationKey) {
		player.sendSystemMessage(Component.translatable(translationKey));
	}
}
