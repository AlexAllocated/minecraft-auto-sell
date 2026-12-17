package dev.alexallocated.autosell;

import net.minecraft.world.item.ItemStack;

import java.util.List;

public record InventoryOccupancy(int occupiedSlots, int totalItems) {
	public static final int MAIN_INVENTORY_SIZE = 36;
	public static final int NEAR_FULL_SLOTS = MAIN_INVENTORY_SIZE - 3;
	public static final InventoryOccupancy EMPTY = new InventoryOccupancy(0, 0);

	public static InventoryOccupancy measure(List<ItemStack> slots) {
		if (slots.size() != MAIN_INVENTORY_SIZE) {
			return EMPTY;
		}
		int occupied = 0;
		int total = 0;
		for (ItemStack stack : slots) {
			if (!stack.isEmpty()) {
				occupied++;
				total += stack.getCount();
			}
		}
		return new InventoryOccupancy(occupied, total);
	}

	public boolean isFull() {
		return occupiedSlots == MAIN_INVENTORY_SIZE;
	}

	public boolean isAtLeastNearFull() {
		return occupiedSlots >= NEAR_FULL_SLOTS;
	}
}
