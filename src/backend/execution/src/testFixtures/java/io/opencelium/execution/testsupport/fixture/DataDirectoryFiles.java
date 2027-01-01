package io.opencelium.execution.testsupport.fixture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/// The files of a data directory, as another program of the host finds them. A read in the JVM that has the working file
/// open takes the lock of SQLite away, so a test of the lock must come before the first read.
public final class DataDirectoryFiles {

	private static final int LENGTH_OF_A_PART = 16;

	private DataDirectoryFiles() {
	}

	public static List<Path> below(Path dataDirectory) {
		try (Stream<Path> paths = Files.walk(dataDirectory)) {
			return paths.filter(path -> !path.equals(dataDirectory)).toList();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/// `true` when 1 of the files has these characters, in an encoding that has ASCII characters as they are.
	public static boolean hold(Path dataDirectory, String text) {
		return hold(dataDirectory, text.getBytes(StandardCharsets.UTF_8));
	}

	public static boolean hold(Path dataDirectory, byte[] bytes) {
		String searched = textOf(bytes);
		return contents(dataDirectory).stream().anyMatch(content -> content.contains(searched));
	}

	/// The number of the parts that are in 1 of the files, when the bytes are divided into parts of 16 bytes. SQLite divides a
	/// large value between its pages, so a full value is not always in 1 piece.
	public static long partsIn(Path dataDirectory, byte[] bytes) {
		List<String> files = contents(dataDirectory);
		return IntStream.range(0, bytes.length / LENGTH_OF_A_PART)
			.mapToObj(part -> textOf(
					Arrays.copyOfRange(bytes, part * LENGTH_OF_A_PART, (part + 1) * LENGTH_OF_A_PART)))
			.filter(part -> files.stream().anyMatch(file -> file.contains(part)))
			.count();
	}

	/// The bytes of each file, as 1 character for each byte.
	private static List<String> contents(Path dataDirectory) {
		return below(dataDirectory).stream().filter(Files::isRegularFile).map(DataDirectoryFiles::contentOf).toList();
	}

	static String textOf(byte[] bytes) {
		return new String(bytes, StandardCharsets.ISO_8859_1);
	}

	/// Copies the files as they are now, as a crash leaves them on the disk.
	public static void copy(Path dataDirectory, Path emptyDirectory) {
		try {
			for (Path path : below(dataDirectory)) {
				Files.copy(path, emptyDirectory.resolve(dataDirectory.relativize(path)));
			}
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/// SQLite can delete a side file between the list and the read.
	private static String contentOf(Path file) {
		try {
			return textOf(Files.readAllBytes(file));
		}
		catch (NoSuchFileException deleted) {
			return "";
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
