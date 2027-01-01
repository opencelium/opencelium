package io.opencelium.execution.testsupport.fixture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import io.opencelium.execution.state.WorkingFile;

/// The working file of the engines whose tests do not look at it. All of them share it, and it stays open until the JVM ends.
public final class SharedWorkingFile {

	private static final WorkingFile FILE = open();

	private SharedWorkingFile() {
	}

	public static WorkingFile get() {
		return FILE;
	}

	private static WorkingFile open() {
		try {
			Path directory = Files.createTempDirectory("working-file-");
			WorkingFile file = WorkingFile.open(directory, Thread.ofPlatform().daemon().factory());
			Runtime.getRuntime().addShutdownHook(new Thread(() -> {
				file.close();
				delete(directory);
			}));
			return file;
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static void delete(Path directory) {
		try (Stream<Path> paths = Files.walk(directory)) {
			paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
