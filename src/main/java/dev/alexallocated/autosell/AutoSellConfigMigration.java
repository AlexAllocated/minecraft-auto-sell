package dev.alexallocated.autosell;

public final class AutoSellConfigMigration {
	public static final int CURRENT_VERSION = 2;
	private static final int LEGACY_DEFAULT_CLICK_DELAY_TICKS = 3;
	private static final int LEGACY_CLOSE_TICKS = 10;

	private AutoSellConfigMigration() {
	}

	public static int closeTicks(int configVersion, int configuredValue, int newDefault) {
		return configVersion < 2 && configuredValue == LEGACY_CLOSE_TICKS ? newDefault : configuredValue;
	}

	public static int clickDelayTicks(int configVersion, int configuredValue) {
		if (configVersion < 1 && configuredValue == LEGACY_DEFAULT_CLICK_DELAY_TICKS) {
			return AutoSellSettings.DEFAULT_CLICK_DELAY_TICKS;
		}
		return configuredValue;
	}
}
