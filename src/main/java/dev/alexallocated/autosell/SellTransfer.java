package dev.alexallocated.autosell;

import it.unimi.dsi.fastutil.ints.Int2ObjectMaps;
import net.minecraft.network.HashedStack;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Consumer;

/** One sell window. Each source slot is used at most once, even if the farm refills it. */
final class SellTransfer {
	private final ChestMenu menu;
	private final Inventory inventory;
	private final List<Integer> depositSlots = new ArrayList<>();
	private final Deque<Integer> queued;
	private int deposited;
	private int freeSlots;
	private int expectedDeposits;

	SellTransfer(ChestMenu menu, Inventory inventory) {
		this.menu = menu;
		this.inventory = inventory;
		// The bottom-right confirmation button can arrive after the screen opens.
		int button = menu.getContainer().getContainerSize() - 1;
		List<TransferSlotSelector.SlotView> slots = new ArrayList<>();
		for (int index = 0; index < menu.slots.size(); index++) {
			Slot slot = menu.getSlot(index);
			if (slot.container == menu.getContainer() && slot.getContainerSlot() != button && !slot.hasItem()) {
				depositSlots.add(index);
			}
			slots.add(new TransferSlotSelector.SlotView(
					index, slot.container == inventory, slot.getContainerSlot(), slot.hasItem()
			));
		}
		freeSlots = depositSlots.size();
		queued = new ArrayDeque<>(TransferSlotSelector.selectMainInventorySlots(slots, freeSlots));
	}

	static boolean ready(ChestMenu menu) {
		// A newly opened client menu already shows local player slots. Wait for
		// server content before using them. Some plugins use state ID zero.
		int button = menu.getContainer().getContainerSize() - 1;
		return menu.getStateId() != 0 || !menu.getContainer().getItem(button).isEmpty();
	}

	boolean matches(ChestMenu current) {
		return current == menu && menu.getCarried().isEmpty();
	}

	// Player slots can refill before the next tick. Count only server changes in
	// initially empty deposit slots, ignoring button updates and menu state IDs.
	void observe() {
		deposited = 0;
		freeSlots = 0;
		for (int index : depositSlots) {
			int count = menu.getSlot(index).getItem().getCount();
			deposited += count;
			if (count == 0) {
				freeSlots++;
			}
		}
	}

	boolean hasNext() {
		return freeSlots > 0 && !queued.isEmpty();
	}

	List<Integer> sendBatch(int batchSize, Consumer<ServerboundContainerClickPacket> send) {
		if (!acknowledged() || !menu.getCarried().isEmpty()) {
			return List.of();
		}
		int limit = Math.min(batchSize, freeSlots);
		List<Integer> batch = new ArrayList<>(limit);
		expectedDeposits = deposited;
		while (!queued.isEmpty() && batch.size() < limit) {
			int index = queued.removeFirst();
			Slot slot = menu.getSlot(index);
			if (slot.container == inventory && slot.hasItem() && slot.mayPickup(inventory.player)) {
				batch.add(index);
				expectedDeposits += slot.getItem().getCount();
			}
		}

		// Like Shift-double-click, send one QUICK_MOVE per source in the same tick.
		// Leave local slots untouched so only server updates count as deposits.
		for (int index : batch) {
			send.accept(new ServerboundContainerClickPacket(
					menu.containerId, menu.getStateId(), (short) index, (byte) 0,
					ContainerInput.QUICK_MOVE, Int2ObjectMaps.emptyMap(), HashedStack.EMPTY
			));
		}
		return batch;
	}

	boolean acknowledged() {
		return deposited >= expectedDeposits;
	}

	int deposited() {
		return deposited;
	}

	int expectedDeposits() {
		return expectedDeposits;
	}

	int remaining() {
		return queued.size();
	}

	static int reducedBatchSize(int current) {
		return Math.max(1, current / 2);
	}
}
