package dev.alexallocated.autosell;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AutoSellConfigMigrationTest {
	@Test
	void legacyDefaultClickDelayMigratesToAcknowledgedDefault() {
		assertEquals(1, AutoSellConfigMigration.clickDelayTicks(0, 3));
	}

	@Test
	void legacyCustomClickDelayIsPreserved() {
		assertEquals(5, AutoSellConfigMigration.clickDelayTicks(0, 5));
	}

	@Test
	void currentConfigValueIsPreserved() {
		assertEquals(3, AutoSellConfigMigration.clickDelayTicks(
				AutoSellConfigMigration.CURRENT_VERSION,
				3
		));
	}
}
