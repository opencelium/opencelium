package io.opencelium.startup.setup.values;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/// The description of the data directory, which each application gives with its own help text and default.
class DataDirectoryValueTest {

	@TempDir
	Path tmp;

	@Test
	void ofDescribesTheDataDirectoryWithTheHomeDirectoryAsTilde() {
		SetupValue<Path> value = value(home().resolve("oc/data"));

		assertThat(value.key()).isEqualTo("data-dir");
		assertThat(value.question()).isEqualTo("Data directory");
		assertThat(value.help()).isEqualTo("help");
		assertThat(value.defaultValue()).isEqualTo("~/oc/data");
		assertThat(value.property()).contains(SetupProperty.path("opencelium.data-dir"));
	}

	@Test
	void readGivesTheAbsolutePathAndExpandsTheTilde() {
		SetupValue<Path> value = value(tmp);

		assertThat(value.read().apply(tmp + "/a/../b")).isEqualTo(tmp.resolve("b"));
		assertThat(value.read().apply("~")).isEqualTo(home());
		assertThat(value.read().apply("~/typed/data")).isEqualTo(home().resolve("typed/data"));
	}

	@Test
	void checkAcceptsADirectoryAndAPathThatTheStartCanMake() {
		SetupValue<Path> value = value(tmp);

		assertThat(value.check().apply(tmp.toString())).isEmpty();
		assertThat(value.check().apply(tmp.resolve("new/deeper").toString())).isEmpty();
		assertThat(tmp.resolve("new")).doesNotExist();
	}

	@Test
	void checkNamesTheFileWhenThePathIsAFileOrBelowOne() throws IOException {
		Path file = Files.createFile(tmp.resolve("file"));

		assertThat(value(tmp).check().apply(file.toString())).contains(file + " is a file, not a directory.");
		assertThat(value(tmp).check().apply(file.resolve("data").toString()))
				.contains(file.resolve("data") + " cannot be created: " + file + " is a file.");
	}

	@Test
	void checkNamesTheDirectoryWhenTheUserCannotWriteIntoIt() throws IOException {
		assumeTrue(Files.getFileStore(tmp).supportsFileAttributeView("posix")
				&& !"root".equals(System.getProperty("user.name")), "needs permissions and a user that they apply to");
		Path locked = Files.createDirectory(tmp.resolve("locked"));
		Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("r-x------"));

		try {
			assertThat(value(tmp).check().apply(locked.toString())).contains(locked + " is not writable by this user.");
			assertThat(value(tmp).check().apply(locked.resolve("data").toString())).contains(
					locked.resolve("data") + " cannot be created: " + locked + " is not writable by this user.");
		}
		finally {
			Files.setPosixFilePermissions(locked, PosixFilePermissions.fromString("rwx------"));
		}
	}

	@Test
	void checkNamesTheCodeWithoutThePathWhenThePathHasAControlCharacter() {
		assertThat(value(tmp).check().apply(tmp + "/oc\nx"))
				.contains("The data directory has the control character U+000A.");
		assertThat(value(tmp).check().apply(tmp + "/oc\u202Ex"))
				.contains("The data directory has the control character U+202E.");
	}

	private SetupValue<Path> value(Path defaultDir) {
		return DataDirectoryValue.of("help", defaultDir, home());
	}

	private Path home() {
		return tmp.resolve("home");
	}

}
