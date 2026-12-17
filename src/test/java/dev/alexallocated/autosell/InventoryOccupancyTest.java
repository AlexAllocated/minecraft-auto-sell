package dev.alexallocated.autosell;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryOccupancyTest {
	@Test
	void partiallyFilledStacksInAllThirtySixSlotsAreFull() {
		assertTrue(new InventoryOccupancy(36, 36).isFull());
	}

	@Test
	void oneToThreeMissingStacksQualifyForRecoveryButNotAnImmediateSale() {
		for (int occupied = 33; occupied <= 35; occupied++) {
			var inventory = new InventoryOccupancy(occupied, occupied * 64);
			assertFalse(inventory.isFull());
			assertTrue(inventory.isAtLeastNearFull());
		}
	}

	@Test
	void lowerOccupancyDoesNotQualifyForASaleOnRefresh() {
		assertFalse(InventoryOccupancy.EMPTY.isAtLeastNearFull());
		assertFalse(new InventoryOccupancy(32, 32 * 64).isAtLeastNearFull());
	}
}
