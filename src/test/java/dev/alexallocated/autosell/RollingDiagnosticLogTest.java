package dev.alexallocated.autosell;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class RollingDiagnosticLogTest {
	@TempDir
	Path temporaryDirectory;

	@Test
	void archivesThePreviousSessionWhenOpened() throws IOException {
		Path current = temporaryDirectory.resolve("autosell-debug.log");
		Path previous = temporaryDirectory.resolve("autosell-debug-previous.log");
		Files.writeString(current, "older session\n");

		try (RollingDiagnosticLog log = new RollingDiagnosticLog(current, previous, 1024)) {
			log.append("new session");
		}

		assertEquals("older session\n", Files.readString(previous));
		assertEquals("new session\n", Files.readString(current));
	}

	@Test
	void rotatesBeforeTheConfiguredLimitIsExceeded() throws IOException {
		Path current = temporaryDirectory.resolve("autosell-debug.log");
		Path previous = temporaryDirectory.resolve("autosell-debug-previous.log");

		try (RollingDiagnosticLog log = new RollingDiagnosticLog(current, previous, 10)) {
			log.append("12345");
			log.append("67890");
		}

		assertEquals("12345\n", Files.readString(previous));
		assertEquals("67890\n", Files.readString(current));
	}

	@Test
	void flushMakesBufferedEventsAvailableWhileTheLogIsOpen() throws IOException {
		Path current = temporaryDirectory.resolve("autosell-debug.log");
		Path previous = temporaryDirectory.resolve("autosell-debug-previous.log");

		try (RollingDiagnosticLog log = new RollingDiagnosticLog(current, previous, 1024)) {
			log.append("incident details");
			log.flush();
			assertEquals("incident details\n", Files.readString(current));
		}
	}

	@Test
	void rejectsInvalidSizeLimit() {
		Path current = temporaryDirectory.resolve("autosell-debug.log");
		Path previous = temporaryDirectory.resolve("autosell-debug-previous.log");

		assertThrows(IllegalArgumentException.class,
				() -> new RollingDiagnosticLog(current, previous, 0));
	}
}
