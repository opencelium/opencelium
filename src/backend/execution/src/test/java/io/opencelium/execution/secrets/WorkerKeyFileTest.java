package io.opencelium.execution.secrets;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.common.transport.WorkerPublicKeys;
import io.opencelium.execution.host.BootstrapPropertyException;
import io.opencelium.execution.testsupport.fixture.KeyTexts;

import static io.opencelium.execution.testsupport.assertion.SignatureAssertions.isSignatureOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// The keys identify a worker. So the file with them must never get new keys, and no other system user may read it.
class WorkerKeyFileTest {

	private static final byte[] MESSAGE = "a message of a worker".getBytes(StandardCharsets.UTF_8);

	@TempDir
	Path tmp;

	@Test
	void loadOrCreateGivesTheSameKeysWhenTheWorkerStartsAgain() {
		WorkerPublicKeys first = new WorkerKeyFile(tmp).loadOrCreate().publicKeys();

		WorkerKeys second = new WorkerKeyFile(tmp).loadOrCreate();

		assertThat(second.publicKeys().encryptionKey()).isEqualTo(first.encryptionKey());
		assertThat(second.publicKeys().signatureKey()).isEqualTo(first.signatureKey());
		assertThat(isSignatureOf(first.signatureKey(), MESSAGE, second.sign(MESSAGE)))
			.as("the signature after the second start, with the public key of the first start")
			.isTrue();
	}

	@Test
	void loadOrCreateGivesOtherKeysWhenTheDataDirectoryIsAnotherOne() throws IOException {
		WorkerPublicKeys first = keysIn("first").publicKeys();

		WorkerPublicKeys second = keysIn("second").publicKeys();

		assertThat(second.encryptionKey()).isNotEqualTo(first.encryptionKey());
		assertThat(second.signatureKey()).isNotEqualTo(first.signatureKey());
	}

	@Test
	@DisabledOnOs(OS.WINDOWS)
	void loadOrCreateGivesOnlyTheSystemUserAccessWhenTheFileIsNew() {
		new WorkerKeyFile(tmp).loadOrCreate();

		assertThat(permissionsOf(file())).isEqualTo("rw-------");
	}

	/// A system user that opens the file before its permissions are correct can read the keys later too. The moment is short,
	/// so 1 file does not show it.
	@Test
	@DisabledOnOs(OS.WINDOWS)
	void loadOrCreateGivesNoOtherSystemUserAccessFromTheMomentThatTheFileExists() throws Exception {
		Set<String> permissions = ConcurrentHashMap.newKeySet();

		for (int i = 0; i < 300; i++) {
			Path directory = Files.createDirectory(tmp.resolve("data-" + i));
			try (var _ = new PermissionWatch(directory, permissions)) {
				new WorkerKeyFile(directory).loadOrCreate();
			}
		}

		assertThat(permissions).as("the permissions of each file at each moment").containsExactly("rw-------");
	}

	/// For example after the copy of a data directory to another host.
	@Test
	@DisabledOnOs(OS.WINDOWS)
	void loadOrCreateTakesTheAccessOfOtherSystemUsersAwayWhenTheFileExists() throws IOException {
		new WorkerKeyFile(tmp).loadOrCreate();
		Files.setPosixFilePermissions(file(), PosixFilePermissions.fromString("rw-r--r--"));

		new WorkerKeyFile(tmp).loadOrCreate();

		assertThat(permissionsOf(file())).isEqualTo("rw-------");
	}

	static Stream<Arguments> damages() {
		return Stream.of(Arguments.of("an empty file", (UnaryOperator<String>) _ -> ""),
				Arguments.of("the first half only", (UnaryOperator<String>) keys -> keys.substring(0, keys.length() / 2)),
				Arguments.of("a text before the keys", (UnaryOperator<String>) keys -> "x" + keys),
				Arguments.of("another text", (UnaryOperator<String>) _ -> "The keys are in the safe.\n"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("damages")
	void loadOrCreateStopsTheStartWithoutAKeyTextAndKeepsTheFileWhenItIsDamaged(String name,
			UnaryOperator<String> damage) throws IOException {
		new WorkerKeyFile(tmp).loadOrCreate();
		List<String> keys = KeyTexts.in(file());
		String damaged = damage.apply(Files.readString(file()));
		Files.writeString(file(), damaged);

		assertStopsTheStart(keys);

		assertThat(Files.readString(file())).as("the file with " + name).isEqualTo(damaged);
	}

	/// The text still has the form of a key. Without this check, the worker would sign with a key that does not fit its public
	/// key, and core would ignore it without an error.
	@Test
	void loadOrCreateStopsTheStartWhenOneCharacterOfAKeyIsAnotherOne() throws IOException {
		new WorkerKeyFile(tmp).loadOrCreate();
		String content = Files.readString(file());
		List<String> keys = KeyTexts.in(file());
		assertThat(keys).as("the keys in the file").hasSizeGreaterThanOrEqualTo(2);

		for (String key : keys) {
			int middle = key.length() / 2;
			String changed = key.substring(0, middle) + (key.charAt(middle) == '0' ? '1' : '0') + key.substring(middle + 1);
			Files.writeString(file(), content.replace(key, changed));

			assertStopsTheStart(keys);
		}
	}

	/// For example a start with another system user.
	@Test
	void loadOrCreateStopsTheStartAndKeepsTheFileWhenTheSystemUserCannotReadIt() throws IOException {
		assumeTrue(posixAndNotRoot(), "needs POSIX permissions and a user that they apply to");
		new WorkerKeyFile(tmp).loadOrCreate();
		String content = Files.readString(file());
		List<String> keys = KeyTexts.in(file());
		Files.setPosixFilePermissions(file(), Set.of());

		assertStopsTheStart(keys);

		Files.setPosixFilePermissions(file(), PosixFilePermissions.fromString("rw-------"));
		assertThat(Files.readString(file())).isEqualTo(content);
	}

	private WorkerKeys keysIn(String directory) throws IOException {
		return new WorkerKeyFile(Files.createDirectory(tmp.resolve(directory))).loadOrCreate();
	}

	private Path file() {
		return tmp.resolve("worker.keys");
	}

	/// With the causes, because the log shows them at the level DEBUG.
	private void assertStopsTheStart(List<String> keys) {
		assertThatExceptionOfType(BootstrapPropertyException.class).isThrownBy(() -> new WorkerKeyFile(tmp).loadOrCreate())
			.withMessageContaining(file().toString())
			.satisfies(failure -> assertThat(keys).noneMatch(key -> KeyTexts.hasAPartOf(key, traceOf(failure))));
	}

	private static String traceOf(Throwable failure) {
		StringWriter trace = new StringWriter();
		failure.printStackTrace(new PrintWriter(trace, true));
		return trace.toString();
	}

	private static boolean posixAndNotRoot() {
		return FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
				&& !"root".equals(System.getProperty("user.name"));
	}

	private static String permissionsOf(Path file) {
		try {
			return PosixFilePermissions.toString(Files.getPosixFilePermissions(file));
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static final class PermissionWatch implements AutoCloseable {

		private final Path directory;

		private final Set<String> permissions;

		private final Thread thread;

		private volatile boolean closed;

		PermissionWatch(Path directory, Set<String> permissions) {
			this.directory = directory;
			this.permissions = permissions;
			this.thread = Thread.ofPlatform().daemon().start(this::watch);
		}

		@Override
		public void close() throws InterruptedException {
			closed = true;
			thread.join();
		}

		private void watch() {
			boolean last;
			do {
				last = closed;
				look();
			}
			while (!last);
		}

		private void look() {
			try (DirectoryStream<Path> files = Files.newDirectoryStream(directory)) {
				for (Path file : files) {
					permissions.add(PosixFilePermissions.toString(Files.getPosixFilePermissions(file)));
				}
			}
			catch (NoSuchFileException renamed) {
				// A file can have another name between the list and the look. The next look finds it.
			}
			catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}

	}

}
