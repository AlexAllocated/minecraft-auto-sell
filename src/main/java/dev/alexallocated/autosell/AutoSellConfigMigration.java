package dev.alexallocated.autosell;

public final class AutoSellConfigMigration {
	public static final int CURRENT_VERSION = 1;
	private static final int LEGACY_DEFAULT_CLICK_DELAY_TICKS = 3;

	private AutoSellConfigMigration() {
	}

	public static int clickDelayTicks(int configVersion, int configuredValue) {
		if (configVersion < CURRENT_VERSION && configuredValue == LEGACY_DEFAULT_CLICK_DELAY_TICKS) {
			return AutoSellSettings.DEFAULT_CLICK_DELAY_TICKS;
		}
		return configuredValue;
	}
}
