package io.opencelium.startup.setup.values;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.testsupport.fixture.ValueSources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The setup file: {@code key: value} lines in YAML, one key for each question. Each value is the text as written,
 * stripped, without YAML's type guessing, so it means what the same text typed at the prompt means. An absent or
 * blank key is asked later; an unknown or duplicated key, a value that is not one value, and a file that is
 * missing, unreadable or broken stop the setup naming the key or the file, so a typo never becomes a question
 * without a message.
 */
class SetupFileTest {

	private static final List<String> KEYS = List.of("data-dir", "port", "mongo", "mongo-uri", "master-key",
			"admin-username");

	@TempDir
	Path tmp;

	@Test
	void loadReadsBothKeys() throws IOException {
		Path file = write("data-dir: ./data\nport: 9090\n");

		SetupValues values = load(file);

		assertThat(values.get("data-dir")).contains("./data");
		assertThat(values.get("port")).contains("9090");
	}

	@Test
	void toStringOfTheValuesShowsTheKeysOnly() throws IOException {
		Path file = write("mongo-uri: mongodb://oc:s3cret@db.example/oc\nport: 9090\n");

		assertThat(load(file)).hasToString("SetupValues[mongo-uri, port]");
	}

	@Test
	void loadLeavesKeyEmptyWhenAbsentOrWithoutValue() throws IOException {
		assertThat(load(write("port: 9090\n")).get("data-dir")).isEmpty();
		assertThat(load(write("data-dir:\nport: 9090\n")).get("data-dir")).isEmpty();
		assertThat(load(write("")).get("port")).isEmpty();
	}

	@Test
	void loadReadsQuotedAndUnquotedValuesAlike() throws IOException {
		Path file = write("data-dir: \"/srv/oc #1\"\nport: '9090'\n");

		SetupValues values = load(file);

		assertThat(values.get("data-dir")).contains("/srv/oc #1");
		assertThat(values.get("port")).contains("9090");
	}

	@Test
	void loadTreatsBlankValueAsAbsentAndStripsTheOthers() throws IOException {
		SetupValues values = load(write("data-dir: \"   \"\nport: \" 9090 \"\n"));

		assertThat(values.get("data-dir")).isEmpty();
		assertThat(values.get("port")).contains("9090");
		assertThat(load(write("data-dir: \"\"\n")).get("data-dir")).isEmpty();
	}

	@Test
	void loadKeepsValuesAsWrittenWithoutYamlTypes() throws IOException {
		// YAML 1.1 would read these as null, the octal number 8, true, and a date.
		assertThat(load(write("data-dir: ~\nport: 010\n")).values())
				.containsEntry("data-dir", "~").containsEntry("port", "010");
		assertThat(load(write("data-dir: yes\n")).get("data-dir")).contains("yes");
		assertThat(load(write("data-dir: 2001-01-01\n")).get("data-dir")).contains("2001-01-01");
	}

	@Test
	void loadThrowsNamingKeyWhenKeyIsDuplicated() throws IOException {
		Path file = write("port: 9090\nport: 9091\n");

		assertThatExceptionOfType(SetupFailedException.class).isThrownBy(() -> load(file))
				.withMessage("The setup file " + file + " cannot be read: found duplicate key port (line 2)");
	}

	/// YAML gives a meaning to the first character. A user can put a password into the file by mistake.
	@ParameterizedTest
	@ValueSource(strings = { "*%s", "!%s x", "!a!%s x", "\"\\U%s\"", "%%%s", "[%s" })
	void loadNamesOnlyTheLineWhenTheYamlOfAValueIsNotCorrect(String form) throws IOException {
		String password = "Pw" + UUID.randomUUID();
		Path file = write("port: 9090\npassword: " + form.formatted(password) + "\n");

		assertThatExceptionOfType(SetupFailedException.class).isThrownBy(() -> load(file))
				.withMessageStartingWith("The setup file " + file + " cannot be read: its YAML is not correct (line ")
				.withMessageNotContaining(password.substring(0, 4));
	}

	/// For a number tag, the library throws an error without a line, which quotes the text.
	@Test
	void loadDoesNotQuoteTheValueWhenItsTagIsANumber() throws IOException {
		String password = "Pw" + UUID.randomUUID();
		Path file = write("password: !!int " + password + "\n");

		assertThatExceptionOfType(SetupFailedException.class).isThrownBy(() -> load(file))
				.withMessage("The setup file " + file + " cannot be read: its YAML is not correct");
	}

	@Test
	void loadNamesTheEncodingWhenTheFileIsNotUtf8() throws IOException {
		Path file = Files.write(tmp.resolve("latin-1.yml"), "data-dir: M\u00fcnchen\n".getBytes(StandardCharsets.ISO_8859_1));

		assertThatExceptionOfType(SetupFailedException.class).isThrownBy(() -> load(file))
				.withMessageContaining("MalformedInputException");
	}

	@Test
	void loadThrowsPermissionDeniedWhenFileIsNotReadable() throws IOException {
		assumeTrue(posixAndNotRoot(), "needs POSIX permissions and a user that they apply to");
		Path file = write("port: 9090\n");
		Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
		try {
			assertThatExceptionOfType(SetupFailedException.class).isThrownBy(() -> load(file))
					.withMessage("The setup file " + file + " cannot be read: permission denied");
		}
		finally {
			Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
		}
	}

	@Test
	void loadThrowsPermissionDeniedNotMissingWhenDirectoryIsNotSearchable() throws IOException {
		assumeTrue(posixAndNotRoot(), "needs POSIX permissions and a user that they apply to");
		Path locked = Files.createDirectory(tmp.resolve("locked"));
		Path file = Files.writeString(locked.resolve("setup-values.yml"), "port: 9090\n");
		Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("---------"));
		try {
			assertThatExceptionOfType(SetupFailedException.class).isThrownBy(() -> load(file))
					.withMessage("The setup file " + file + " cannot be read: permission denied");
		}
		finally {
			Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
		}
	}

	@Test
	void loadThrowsNamingFileWhenPathIsADirectory() {
		assertThatExceptionOfType(SetupFailedException.class).isThrownBy(() -> load(tmp))
				.withMessage("The setup file " + tmp + " is a directory, not a file.");
	}

	@Test
	void loadThrowsNamingKeyWhenKeyIsUnknown() throws IOException {
		Path file = write("colour: blue\n");

		SetupFailedException ex = assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> load(file)).actual();

		assertThat(ex.getMessage()).isEqualTo("Unknown key 'colour' in " + file
				+ ". Known keys: data-dir, port, mongo, mongo-uri, master-key, admin-username.\n"
				+ "A template with every key: java -jar oc-app.jar setup --template");
		assertThat(ex.exitCode()).isEqualTo(1);
	}

	@Test
	void loadThrowsNamingKeyWhenValueIsNotOneValue() throws IOException {
		Path file = write("port: [9090, 9091]\n");

		assertThatExceptionOfType(SetupFailedException.class).isThrownBy(() -> load(file))
				.withMessage("Bad value: port in " + file + ": one value is expected.");
	}

	@Test
	void loadThrowsNamingFileWhenFileIsMissing() {
		Path file = tmp.resolve("missing.yml");

		SetupFailedException ex = assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> load(file)).actual();

		assertThat(ex.getMessage()).isEqualTo("The setup file " + file + " does not exist.");
		assertThat(ex.exitCode()).isEqualTo(1);
	}

	@Test
	void loadThrowsNamingFileWhenYamlIsBroken() throws IOException {
		Path file = write("port: [\n");

		assertThatExceptionOfType(SetupFailedException.class).isThrownBy(() -> load(file))
				.withMessageStartingWith("The setup file " + file + " cannot be read: ");
	}

	@Test
	void loadThrowsNamingFileWhenTopLevelIsNotKeyValueLines() throws IOException {
		Path file = write("- data-dir\n- port\n");

		assertThatExceptionOfType(SetupFailedException.class).isThrownBy(() -> load(file))
				.withMessage("The setup file " + file + " must hold key: value lines.");
	}

	private static SetupValues load(Path file) {
		return SetupFile.load(file, KEYS, ValueSources.NAMES);
	}

	private Path write(String content) throws IOException {
		return Files.writeString(tmp.resolve("setup-values.yml"), content);
	}

	private static boolean posixAndNotRoot() {
		return FileSystems.getDefault().supportedFileAttributeViews().contains("posix")
				&& !"root".equals(System.getProperty("user.name"));
	}

}
