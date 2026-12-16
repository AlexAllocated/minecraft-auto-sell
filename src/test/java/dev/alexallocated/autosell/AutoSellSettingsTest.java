package dev.alexallocated.autosell;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AutoSellSettingsTest {
	@Test
	void invalidValuesFallBackToSafeDefaults() {
		AutoSellSettings settings = AutoSellSettings.sanitized("  ", 0, -1, 0, -1, 0, 0, 0, -1, 0, 0, 0, -1);

		assertEquals(AutoSellSettings.defaults(), settings);
	}

	@Test
	void validValuesArePreserved() {
		AutoSellSettings settings = AutoSellSettings.sanitized("Verkaufen", 80, 60, 240, 600, 4, 13, 4, 90, 12, 8, 50, 7);

		assertEquals(new AutoSellSettings("Verkaufen", 80, 60, 240, 600, 4, 13, 4, 90, 12, 8, 50, 7), settings);
	}

	@Test
	void batchSizeIsBoundedByThePlayerInventory() {
		assertEquals(26, AutoSellSettings.defaults().batchSize());
		assertEquals(36, AutoSellSettings.sanitized("Sell", 80, 60, 240, 600, 4, 99, 4, 90, 12, 8, 50, 7).batchSize());
		assertEquals(1, AutoSellSettings.sanitized("Sell", 80, 60, 240, 600, 4, 1, 4, 90, 12, 8, 50, 7).batchSize());
	}

	@Test
	void automaticRetriesCanBeDisabled() {
		AutoSellSettings settings = AutoSellSettings.sanitized("Verkaufen", 80, 60, 240, 600, 4, 13, 4, 90, 12, 8, 50, 0);

		assertEquals(0, settings.maxRetries());
	}
}
