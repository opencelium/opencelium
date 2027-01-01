package io.opencelium.execution.testsupport.fixture;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/// What the next process finds after a crash: a copy of the files of an open working file. It reads each row of each table, so
/// it names no table and no column of the engine.
public final class WorkingFileCopy {

	private static final int IV_LENGTH = 12;

	private static final int TAG_LENGTH = 16;

	private static final String START_OF_A_DATABASE = "SQLite format 3\0";

	private static final int HEADER_OF_THE_SIDE_FILE = 32;

	private static final int HEADER_OF_A_FRAME = 24;

	private final Path directory;

	private final Path database;

	private final Path sideFile;

	/// From before the first read, which moves the content of the side file into the database.
	private final byte[] databaseAtTheCrash;

	private final byte[] sideFileAtTheCrash;

	private WorkingFileCopy(Path directory) {
		this.directory = directory;
		this.database = DataDirectoryFiles.below(directory)
			.stream()
			.filter(Files::isRegularFile)
			.filter(WorkingFileCopy::isADatabase)
			.findFirst()
			.orElseThrow(() -> new AssertionError("The data directory has no SQLite file."));
		this.sideFile = Path.of(database + "-wal");
		this.databaseAtTheCrash = bytesOf(database);
		this.sideFileAtTheCrash = Files.exists(sideFile) ? bytesOf(sideFile) : new byte[0];
	}

	public static WorkingFileCopy of(Path dataDirectory, Path parent) {
		Path copy = newDirectory(parent);
		DataDirectoryFiles.copy(dataDirectory, copy);
		return new WorkingFileCopy(copy);
	}

	/// The data directory of a crash directly after the write of the job message of the run: it has no step of the run.
	public static Path directlyAfterTheJobMessage(String run, Path dataDirectory, Path parent) {
		return of(dataDirectory, parent).afterEachWrite(parent)
			.stream()
			.filter(crash -> !crash.entriesOf(run).isEmpty())
			.findFirst()
			.orElseThrow()
			.directory();
	}

	/// The data directory of the copy, for the start of the next process.
	public Path directory() {
		return directory;
	}

	/// The number of the writes in the side file. SQLite marks the last frame of each write with the size of the database.
	public int writes() {
		return endsOfTheWrites().size();
	}

	/// 1 copy for a crash after each write in the side file, in the order of the writes.
	public List<WorkingFileCopy> afterEachWrite(Path parent) {
		List<WorkingFileCopy> copies = new ArrayList<>();
		for (int end : endsOfTheWrites()) {
			Path copy = newDirectory(parent);
			try {
				Path file = copy.resolve(directory.relativize(database));
				Files.createDirectories(file.getParent());
				Files.write(file, databaseAtTheCrash);
				Files.write(Path.of(file + "-wal"), Arrays.copyOf(sideFileAtTheCrash, end));
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
			copies.add(new WorkingFileCopy(copy));
		}
		return copies;
	}

	private List<Integer> endsOfTheWrites() {
		List<Integer> ends = new ArrayList<>();
		if (sideFileAtTheCrash.length < HEADER_OF_THE_SIDE_FILE) {
			return ends;
		}
		ByteBuffer bytes = ByteBuffer.wrap(sideFileAtTheCrash);
		int pageSize = bytes.getInt(8);
		// Frames of an earlier use of the side file have another salt.
		long salt = bytes.getLong(16);
		int frame = HEADER_OF_THE_SIDE_FILE;
		while (frame + HEADER_OF_A_FRAME + pageSize <= sideFileAtTheCrash.length && bytes.getLong(frame + 8) == salt) {
			int next = frame + HEADER_OF_A_FRAME + pageSize;
			if (bytes.getInt(frame + 4) != 0) {
				ends.add(next);
			}
			frame = next;
		}
		return ends;
	}

	/// The values of each row of each table. A value is a text, a number, an array of bytes or `null`.
	public List<List<Object>> rows() {
		List<List<Object>> rows = new ArrayList<>();
		try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + database);
				Statement statement = connection.createStatement()) {
			List<String> tables = new ArrayList<>();
			try (ResultSet names = statement
				.executeQuery("select name from sqlite_master where type = 'table' and name not like 'sqlite_%'")) {
				while (names.next()) {
					tables.add(names.getString(1));
				}
			}
			for (String table : tables) {
				try (ResultSet found = statement.executeQuery("select * from \"" + table + "\"")) {
					while (found.next()) {
						List<Object> row = new ArrayList<>();
						for (int column = 1; column <= found.getMetaData().getColumnCount(); column++) {
							row.add(found.getObject(column));
						}
						rows.add(row);
					}
				}
			}
		}
		catch (SQLException ex) {
			throw new IllegalStateException("The copy of the working file is not readable.", ex);
		}
		return rows;
	}

	public List<List<Object>> entriesOf(String alias) {
		return rows().stream().filter(row -> row.contains(alias)).toList();
	}

	public List<byte[]> encryptedBytes() {
		return rows().stream()
			.flatMap(List::stream)
			.filter(byte[].class::isInstance)
			.map(byte[].class::cast)
			.toList();
	}

	/// The plaintext of each saved value of the run. The number of the step must be in the row of the value. The job message is
	/// no saved value.
	public List<String> savedValues(String run, byte[] runKey) {
		List<String> values = new ArrayList<>();
		for (List<Object> row : rows()) {
			List<Long> numbers = row.stream()
				.filter(Number.class::isInstance)
				.map(number -> ((Number) number).longValue())
				.distinct()
				.toList();
			row.stream()
				.filter(byte[].class::isInstance)
				.map(byte[].class::cast)
				.forEach(bytes -> numbers.stream()
					.map(step -> decrypt(bytes, runKey, run, step))
					.flatMap(Optional::stream)
					.findFirst()
					.ifPresent(values::add));
		}
		return values;
	}

	/// The form: 12 bytes of the initialization vector, then the value with AES-256-GCM and its tag of 16 bytes. The associated
	/// data binds it to the run and the step. Empty when the bytes are no saved value of this run and this step.
	public static Optional<String> decrypt(byte[] bytes, byte[] runKey, String run, long step) {
		if (bytes.length < IV_LENGTH + TAG_LENGTH) {
			return Optional.empty();
		}
		try {
			Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
			cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(runKey, "AES"),
					new GCMParameterSpec(TAG_LENGTH * 8, bytes, 0, IV_LENGTH));
			cipher.updateAAD(("opencelium-saved-value:" + run + ":" + step).getBytes(StandardCharsets.UTF_8));
			return Optional
				.of(new String(cipher.doFinal(bytes, IV_LENGTH, bytes.length - IV_LENGTH), StandardCharsets.UTF_8));
		}
		catch (GeneralSecurityException refused) {
			return Optional.empty();
		}
	}

	private static boolean isADatabase(Path file) {
		return DataDirectoryFiles.textOf(bytesOf(file)).startsWith(START_OF_A_DATABASE);
	}

	private static byte[] bytesOf(Path file) {
		try {
			return Files.readAllBytes(file);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static Path newDirectory(Path parent) {
		try {
			return Files.createTempDirectory(parent, "crash-");
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

}
