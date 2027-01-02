package io.opencelium.startup.setup;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import io.opencelium.startup.setup.exit.SetupFailedException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The command line of {@code java -jar oc-app.jar}: at most one subcommand, the wizard's own flags, and everything
 * else, which goes to Spring Boot unchanged and in its original order.
 */
class LaunchArgumentsTest {

	@Test
	void parseReadsSetupSubcommand() {
		LaunchArguments arguments = LaunchArguments.parse("setup");

		assertThat(arguments.subcommand()).contains(Subcommand.SETUP);
		assertThat(arguments.springArguments()).isEmpty();
	}

	@Test
	void toStringShowsNoArgumentOfSpringBoot() {
		assertThat(LaunchArguments.parse("setup", "--spring.mongodb.password=s3cret").toString()).contains("SETUP")
				.doesNotContain("s3cret");
	}

	@Test
	void parseReturnsNoSubcommandWhenNoneIsGiven() {
		assertThat(LaunchArguments.parse("--server.port=9090").subcommand()).isEmpty();
	}

	@Test
	void parseThrowsUsageErrorWhenCommandIsUnknown() {
		assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> LaunchArguments.parse("install-service"))
				.withMessageContaining("Unknown command 'install-service'")
				.satisfies(failure -> assertThat(failure.exitCode()).isEqualTo(2));
	}

	@Test
	void parseNamesTheOptionAndNotTheWordWhenAValueStandsAfterASpace() {
		for (String option : new String[] { "--spring.mongodb.password", "--spring.mongodb.password=",
				"--spring.mongodb.password=my", "--spring.mongodb.password my" }) {
			for (String word : new String[] { "s3cret", "secret", "mongodb://oc:s3cret@db.example/oc" }) {
				assertThatExceptionOfType(SetupFailedException.class).as(option + " " + word)
						.isThrownBy(() -> LaunchArguments.parse("--server.port=9091", option, word))
						.withMessageStartingWith("Unknown command after --spring.mongodb.password. Write an option as"
								+ " --spring.mongodb.password=<value>, with quotes when the value has a space.")
						.withMessageNotContaining(word)
						.satisfies(failure -> assertThat(failure.exitCode()).isEqualTo(2));
			}
		}
	}

	@Test
	void parseDoesNotShowAWordThatDoesNotLookLikeACommand() {
		for (String[] arguments : new String[][] { { "s3cret" }, { "setup", "mongodb://oc:s3cret@db.example/oc" },
				{ "--file", "setup-values.yml", "s3cret" }, { "-pS3cret", "s3cret" },
				// The rest of a value with a space, also after a word that is a command or a flag of the setup.
				{ "-Dspring.mongodb.password=correct", "horse" },
				{ "--spring.mongodb.password=correct", "help", "horse" } }) {
			assertThatExceptionOfType(SetupFailedException.class).as(String.join(" ", arguments))
					.isThrownBy(() -> LaunchArguments.parse(arguments))
					.withMessageStartingWith("Unknown command. The word is not shown, because it can be a secret.")
					.withMessageNotContainingAny("s3cret", "S3cret", "correct", "horse");
		}
	}

	@Test
	void parseNamesAnUnknownCommandAfterAFlagOfTheSetup() {
		assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> LaunchArguments.parse("--batch", "setpu"))
				.withMessageContaining("Unknown command 'setpu'.");
	}

	@Test
	void parseReadsFilePathInAllSpellings() {
		assertThat(LaunchArguments.parse("setup", "--file", "setup-values.yml").setupFile())
				.contains(Path.of("setup-values.yml"));
		assertThat(LaunchArguments.parse("setup", "--file=setup-values.yml").setupFile())
				.contains(Path.of("setup-values.yml"));
		assertThat(LaunchArguments.parse("setup", "-f", "setup-values.yml").setupFile())
				.contains(Path.of("setup-values.yml"));
	}

	@Test
	void parseReadsTemplateFlag() {
		assertThat(LaunchArguments.parse("setup", "--template").template()).isTrue();
		assertThat(LaunchArguments.parse("setup").template()).isFalse();
	}

	@Test
	void parseLeavesFileEmptyWhenFlagIsAbsent() {
		assertThat(LaunchArguments.parse("setup").setupFile()).isEmpty();
	}

	@Test
	void parseThrowsUsageErrorWhenFileFlagHasNoPath() {
		assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> LaunchArguments.parse("setup", "--file"))
				.withMessageContaining("--file")
				.satisfies(failure -> assertThat(failure.exitCode()).isEqualTo(2));
		// The next option is not a path.
		assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> LaunchArguments.parse("setup", "--file", "--batch"))
				.withMessageContaining("--file");
		assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> LaunchArguments.parse("setup", "-f"))
				.withMessageContaining("--file");
	}

	@Test
	void parseReadsBatchFlag() {
		assertThat(LaunchArguments.parse("--batch").batch()).isTrue();
		assertThat(LaunchArguments.parse("setup").batch()).isFalse();
	}

	@Test
	void parseReadsHelpInAllThreeSpellings() {
		assertThat(LaunchArguments.parse("--help").help()).isTrue();
		assertThat(LaunchArguments.parse("-h").help()).isTrue();
		assertThat(LaunchArguments.parse("help").help()).isTrue();
		assertThat(LaunchArguments.parse("setup").help()).isFalse();
	}

	@Test
	void parseKeepsSpringArgumentsInOrderAndStripsTheWizardOnes() {
		LaunchArguments arguments = LaunchArguments.parse("--server.port=9091", "setup", "--batch",
				"--spring.mongodb.uri=mongodb://db.example/oc", "--file", "a.yml", "--logging.level.root=INFO");

		assertThat(arguments.springArguments()).containsExactly("--server.port=9091",
				"--spring.mongodb.uri=mongodb://db.example/oc", "--logging.level.root=INFO");
	}

}
