package dev.alexallocated.autosell;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;

final class AutoSellDebugLog implements AutoCloseable {
	static final String RELATIVE_PATH = "logs/autosell-debug.log";
	static final String PREVIOUS_RELATIVE_PATH = "logs/autosell-debug-previous.log";
	private static final Logger LOGGER = LoggerFactory.getLogger("autosell");
	private static final long MAX_LOG_BYTES = 4L * 1024L * 1024L;

	private final Path path;
	private RollingDiagnosticLog output;
	private long sequence;
	private boolean failureReported;

	private AutoSellDebugLog(Path path, RollingDiagnosticLog output) {
		this.path = path;
		this.output = output;
	}

	static AutoSellDebugLog create(AutoSellSettings settings) {
		Path gameDirectory = FabricLoader.getInstance().getGameDir();
		Path currentPath = gameDirectory.resolve(RELATIVE_PATH);
		Path previousPath = gameDirectory.resolve(PREVIOUS_RELATIVE_PATH);
		try {
			RollingDiagnosticLog output = new RollingDiagnosticLog(currentPath, previousPath, MAX_LOG_BYTES);
			AutoSellDebugLog log = new AutoSellDebugLog(currentPath, output);
			log.event("session_start", String.join(
					" ",
					"modVersion=" + versionOf("autosell"),
					"minecraftVersion=" + versionOf("minecraft"),
					"java=" + quoted(System.getProperty("java.version")),
					"os=" + quoted(System.getProperty("os.name")),
					"maxFileBytes=" + MAX_LOG_BYTES,
					"previousLog=" + quoted(PREVIOUS_RELATIVE_PATH),
					"settings=" + quoted(settings.toString())
			));
			return log;
		} catch (IOException exception) {
			LOGGER.warn("Could not create dedicated Auto Sell diagnostic log at {}", currentPath, exception);
			return new AutoSellDebugLog(currentPath, null);
		}
	}

	boolean event(String name, String details) {
		if (output == null) {
			return false;
		}

		String safeDetails = details == null ? "" : details.replace("\r", "\\r").replace("\n", "\\n");
		String line = "%s | #%06d | %s%s".formatted(
				Instant.now(),
				++sequence,
				name,
				safeDetails.isBlank() ? "" : " | " + safeDetails
		);
		try {
			output.append(line);
			if (isCheckpoint(name)) {
				output.flush();
			}
			return true;
		} catch (IOException | IllegalStateException exception) {
			if (!failureReported) {
				failureReported = true;
				LOGGER.warn("Could not continue writing Auto Sell diagnostics to {}", path, exception);
			}
			closeQuietly();
			return false;
		}
	}

	Path path() {
		return path;
	}

	@Override
	public void close() {
		event("session_end", "reason=client_stopping");
		closeQuietly();
	}

	private void closeQuietly() {
		if (output == null) {
			return;
		}

		try {
			output.close();
		} catch (IOException exception) {
			if (!failureReported) {
				failureReported = true;
				LOGGER.warn("Could not close Auto Sell diagnostic log at {}", path, exception);
			}
		} finally {
			output = null;
		}
	}

	private static String versionOf(String modId) {
		return FabricLoader.getInstance().getModContainer(modId)
				.map(container -> container.getMetadata().getVersion().getFriendlyString())
				.orElse("unknown");
	}

	private static boolean isCheckpoint(String eventName) {
		return switch (eventName) {
			case "session_start", "session_end", "heartbeat", "incident_marker", "automatic_disable",
					"world_left", "connection_reset" -> true;
			default -> false;
		};
	}

	private static String quoted(String value) {
		return '"' + String.valueOf(value).replace("\"", "\\\"") + '"';
	}
}
