package dev.alexallocated.autosell;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

final class AutoSellConfigStore {
	private static final Logger LOGGER = LoggerFactory.getLogger("autosell");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private AutoSellConfigStore() {
	}

	static AutoSellSettings load(Path configPath) {
		AutoSellSettings settings = AutoSellSettings.defaults();

		if (Files.exists(configPath)) {
			try {
				ConfigData data = GSON.fromJson(Files.readString(configPath), ConfigData.class);
				if (data != null) {
					settings = AutoSellSettings.sanitized(
							data.windowTitle,
							data.screenTimeoutTicks,
							data.nearFullResyncTicks,
							data.stallCheckTicks,
							data.partialRecheckTicks,
							data.maxFailedRefreshes,
							data.batchSize,
							AutoSellConfigMigration.clickDelayTicks(data.configVersion, data.clickDelayTicks),
							data.clickAckTimeoutTicks,
							AutoSellConfigMigration.closeTicks(data.configVersion, data.closeDelayTicks,
									AutoSellSettings.DEFAULT_CLOSE_DELAY_TICKS),
							AutoSellConfigMigration.closeTicks(data.configVersion, data.postCloseDelayTicks,
									AutoSellSettings.DEFAULT_POST_CLOSE_DELAY_TICKS),
							data.retryDelayTicks,
							data.maxRetries
					);
				}
			} catch (IOException | JsonParseException exception) {
				LOGGER.warn("Could not read {}; using safe defaults", configPath, exception);
			}
		}

		save(configPath, settings);
		return settings;
	}

	private static void save(Path configPath, AutoSellSettings settings) {
		try {
			Files.createDirectories(configPath.getParent());
			Files.writeString(configPath, GSON.toJson(ConfigData.from(settings)));
		} catch (IOException exception) {
			LOGGER.warn("Could not write {}", configPath, exception);
		}
	}

	private static final class ConfigData {
		private int configVersion;
		private String windowTitle = AutoSellSettings.DEFAULT_WINDOW_TITLE;
		private int screenTimeoutTicks = AutoSellSettings.DEFAULT_SCREEN_TIMEOUT_TICKS;
		private int nearFullResyncTicks = AutoSellSettings.DEFAULT_NEAR_FULL_RESYNC_TICKS;
		private int stallCheckTicks = AutoSellSettings.DEFAULT_STALL_CHECK_TICKS;
		private int partialRecheckTicks = AutoSellSettings.DEFAULT_PARTIAL_RECHECK_TICKS;
		private int maxFailedRefreshes = AutoSellSettings.DEFAULT_MAX_FAILED_REFRESHES;
		private int batchSize = AutoSellSettings.DEFAULT_BATCH_SIZE;
		private int clickDelayTicks = AutoSellSettings.DEFAULT_CLICK_DELAY_TICKS;
		private int clickAckTimeoutTicks = AutoSellSettings.DEFAULT_CLICK_ACK_TIMEOUT_TICKS;
		private int closeDelayTicks = AutoSellSettings.DEFAULT_CLOSE_DELAY_TICKS;
		private int postCloseDelayTicks = AutoSellSettings.DEFAULT_POST_CLOSE_DELAY_TICKS;
		private int retryDelayTicks = AutoSellSettings.DEFAULT_RETRY_DELAY_TICKS;
		private int maxRetries = AutoSellSettings.DEFAULT_MAX_RETRIES;

		private static ConfigData from(AutoSellSettings settings) {
			ConfigData data = new ConfigData();
			data.configVersion = AutoSellConfigMigration.CURRENT_VERSION;
			data.windowTitle = settings.windowTitle();
			data.screenTimeoutTicks = settings.screenTimeoutTicks();
			data.nearFullResyncTicks = settings.nearFullResyncTicks();
			data.stallCheckTicks = settings.stallCheckTicks();
			data.partialRecheckTicks = settings.partialRecheckTicks();
			data.maxFailedRefreshes = settings.maxFailedRefreshes();
			data.batchSize = settings.batchSize();
			data.clickDelayTicks = settings.clickDelayTicks();
			data.clickAckTimeoutTicks = settings.clickAckTimeoutTicks();
			data.closeDelayTicks = settings.closeDelayTicks();
			data.postCloseDelayTicks = settings.postCloseDelayTicks();
			data.retryDelayTicks = settings.retryDelayTicks();
			data.maxRetries = settings.maxRetries();
			return data;
		}
	}
}
