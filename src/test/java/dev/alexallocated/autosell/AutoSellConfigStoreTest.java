package dev.alexallocated.autosell;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

class AutoSellConfigStoreTest {
	@TempDir
	Path dir;

	@Test
	void upgradesAnExistingConfigAndSavesTheNewDefaults() throws IOException {
		Path file = dir.resolve("autosell.json");
		Files.writeString(file, """
				{"configVersion":2, "batchSize":14, "closeDelayTicks":10, "postCloseDelayTicks":1,
				 "nearFullResyncTicks":180, "clickDelayTicks":3, "maxRetries":0}
				""");
		AutoSellSettings settings = AutoSellConfigStore.load(file);
		assertEquals(14, settings.batchSize());
		assertEquals(10, settings.closeDelayTicks());
		assertEquals(1, settings.postCloseDelayTicks());
		assertEquals(180, settings.nearFullResyncTicks());
		assertEquals(3, settings.clickDelayTicks());
		assertEquals(0, settings.maxRetries());
		var saved = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
		assertEquals(3, saved.get("configVersion").getAsInt());
		assertEquals(300, saved.get("stallCheckTicks").getAsInt());
		assertEquals(1200, saved.get("partialRecheckTicks").getAsInt());
		assertEquals(3, saved.get("maxFailedRefreshes").getAsInt());
		assertEquals(settings, AutoSellConfigStore.load(file));
	}

	@Test
	void persistsCustomValuesAcrossRestarts() throws IOException {
		Path file = dir.resolve("autosell.json");
		Files.writeString(file, """
				{"configVersion":3, "stallCheckTicks":600, "partialRecheckTicks":2400, "maxFailedRefreshes":2}
				""");
		AutoSellSettings settings = AutoSellConfigStore.load(file);
		assertEquals(600, settings.stallCheckTicks());
		assertEquals(2400, settings.partialRecheckTicks());
		assertEquals(2, settings.maxFailedRefreshes());
		assertEquals(settings, AutoSellConfigStore.load(file));
	}

	@Test
	void nonpositiveLimitsCannotEnableAnEndlessLoop() throws IOException {
		Path file = dir.resolve("autosell.json");
		Files.writeString(file, """
				{"stallCheckTicks":0, "partialRecheckTicks":-15, "maxFailedRefreshes":0}
				""");
		assertEquals(AutoSellSettings.defaults(), AutoSellConfigStore.load(file));
	}
}
