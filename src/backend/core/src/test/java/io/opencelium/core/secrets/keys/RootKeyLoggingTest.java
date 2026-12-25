package io.opencelium.core.secrets.keys;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The complete startup output, as {@code java -jar} prints it, never contains the master key. */
@ExtendWith({OutputCaptureExtension.class, LocalMongo.Cleanup.class})
class RootKeyLoggingTest {

	@TempDir
	Path dataDir;

	/** Each test starts with a master key of its own, so it starts as a new installation. */
	@BeforeEach
	void startAsANewInstallation() {
		LocalMongo.dropKeyCollections(RootKeyLoggingTest.class);
	}

	@Test
	void startupOutputShowsTheBackupWarningButNeverTheGeneratedKey(CapturedOutput output) throws Exception {
		start(Map.of());

		Path file = dataDir.resolve("master.key");
		String key = Files.readString(file).strip();
		assertThat(output).contains("A new master key was generated: " + file).contains("BACK UP THIS FILE NOW")
				.doesNotContain(key);
	}

	@Test
	void startupOutputNamesTheVariableButNeverTheKeyFromIt(CapturedOutput output) {
		byte[] bytes = new byte[32];
		new SecureRandom().nextBytes(bytes);
		String key = Base64.getEncoder().encodeToString(bytes);

		start(Map.of(RootKeyResolver.ENV_VARIABLE, key));

		assertThat(output).contains("Master key loaded from environment variable OC_MASTER_KEY (key id k-01)")
				.doesNotContain(key);
		assertThat(dataDir.resolve("master.key")).doesNotExist();
	}

	@Test
	void startupOutputNeverShowsAKeyThatIsGivenAsThePathOfTheKeyFile(CapturedOutput output) {
		byte[] bytes = new byte[32];
		new SecureRandom().nextBytes(bytes);
		String key = Base64.getEncoder().encodeToString(bytes);

		assertThatThrownBy(() -> start(Map.of("OPENCELIUM_MASTERKEYFILE", key)));

		// The end of the key too: a path makes "/" of a "//", so the whole key alone proves less.
		assertThat(output).contains("APPLICATION FAILED TO START").contains("The value looks like a master key")
				.contains("Property: opencelium.master-key-file").doesNotContain(key)
				.doesNotContain(key.substring(24, 43));
	}

	private void start(Map<String, String> environmentVariables) {
		String mongoUri = CoreStartup.mongoUri(LocalMongo.uriFor(RootKeyLoggingTest.class));
		CoreStartup.run(environmentVariables, dataDir, mongoUri).close();
	}

}
