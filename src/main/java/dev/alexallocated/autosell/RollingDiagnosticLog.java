package dev.alexallocated.autosell;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;

public final class RollingDiagnosticLog implements AutoCloseable {
	private final Path currentPath;
	private final Path previousPath;
	private final long maxBytes;
	private BufferedWriter writer;
	private long currentBytes;

	public RollingDiagnosticLog(Path currentPath, Path previousPath, long maxBytes) throws IOException {
		if (maxBytes <= 0) {
			throw new IllegalArgumentException("maxBytes must be positive");
		}

		this.currentPath = currentPath;
		this.previousPath = previousPath;
		this.maxBytes = maxBytes;

		Path parent = currentPath.toAbsolutePath().getParent();
		if (parent != null) {
			Files.createDirectories(parent);
		}
		archiveCurrentLog();
		openCurrentLog();
	}

	public synchronized void append(String line) throws IOException {
		ensureOpen();
		String record = line + "\n";
		long recordBytes = record.getBytes(StandardCharsets.UTF_8).length;
		if (currentBytes > 0 && currentBytes + recordBytes > maxBytes) {
			rotate();
		}

		writer.write(record);
		currentBytes += recordBytes;
	}

	public synchronized void flush() throws IOException {
		ensureOpen();
		writer.flush();
	}

	@Override
	public synchronized void close() throws IOException {
		if (writer != null) {
			writer.close();
			writer = null;
		}
	}

	private void rotate() throws IOException {
		writer.close();
		writer = null;
		archiveCurrentLog();
		openCurrentLog();
	}

	private void archiveCurrentLog() throws IOException {
		if (Files.exists(currentPath)) {
			Files.move(currentPath, previousPath, StandardCopyOption.REPLACE_EXISTING);
		}
	}

	private void openCurrentLog() throws IOException {
		writer = Files.newBufferedWriter(
				currentPath,
				StandardCharsets.UTF_8,
				StandardOpenOption.CREATE,
				StandardOpenOption.TRUNCATE_EXISTING,
				StandardOpenOption.WRITE
		);
		currentBytes = 0;
	}

	private void ensureOpen() {
		if (writer == null) {
			throw new IllegalStateException("Diagnostic log is closed");
		}
	}
}
