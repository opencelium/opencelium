package io.opencelium.core.setup;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.IntPredicate;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.env.AbstractEnvironment;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import io.opencelium.core.config.OpenCeliumProperties;
import io.opencelium.core.setup.steps.AdminStep;
import io.opencelium.core.setup.steps.DataDirStep;
import io.opencelium.core.setup.steps.MasterKeyStep;
import io.opencelium.core.setup.steps.MongoStep;
import io.opencelium.core.setup.steps.PortStep;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.startup.setup.Wizard;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.files.ConfigLocations;
import io.opencelium.startup.setup.files.PlannedFile;
import io.opencelium.startup.setup.prompt.ConsolePrompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.steps.SummaryStep;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.ValueSource;
import io.opencelium.startup.testsupport.fake.NamedStep;
import io.opencelium.startup.testsupport.fake.ScriptedConsoleIo;
import io.opencelium.startup.testsupport.fixture.ValueSources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/// What core adds to the shared setup: its steps, the names of its variables, the self-host mode and the login box.
class CoreSetupTest {

	private static final String REASON = "no configuration was found";

	@TempDir
	Path tmp;

	private final ScriptedConsoleIo console = new ScriptedConsoleIo();

	private final List<String> ran = new ArrayList<>();

	private boolean started;

	@Test
	void standardStepsAskTheDataDirectoryThePortMongoDbTheMasterKeyAndTheAdminThenShowTheSummary() {
		assertThat(standardSteps()).hasExactlyElementsOfTypes(DataDirStep.class, PortStep.class, MongoStep.class,
				MasterKeyStep.class, AdminStep.class, SummaryStep.class);
	}

	@Test
	void standardStepsHaveTheNamesOfTheirScreens() {
		assertThat(standardSteps()).extracting(SetupStep::name)
				.containsExactly("Data directory", "Web port", "MongoDB", "Master key", "Admin account", "Summary");
	}

	@Test
	void variablesListsEachBootstrapVariableWhenTheEnvironmentHasIt() {
		var variables = Map.ofEntries(Map.entry("PATH", "/usr/bin"), Map.entry("OC_MASTER_KEY", "bm90IGEga2V5"),
				Map.entry("OPENCELIUM_DEPLOYMENTMODE", "self-host"),
				Map.entry("SPRING_MONGODB_URI", "mongodb://db.example/opencelium"), Map.entry("SERVER_PORT", "8080"),
				Map.entry("OC_MONGO_URI", "mongodb://db.example/opencelium"),
				Map.entry("OPENCELIUM_MASTERKEYFILE", "/keys/master.key"), Map.entry("SPRING_MONGODB_DATABASE", "oc"),
				Map.entry("OPENCELIUM_DATADIR", "/srv/oc"), Map.entry("OPENCELIUM_UNKNOWN", "x"),
				Map.entry("OC_OTHER", "x"));
		var setup = new CoreSetup(standardSteps());

		// The order of the values on the first screen: data directory, port, MongoDB, key file, master key, mode.
		assertThat(setup.variables(new EnvironmentSnapshot(variables))).containsExactly("OPENCELIUM_DATADIR",
				"SERVER_PORT", "SPRING_MONGODB_DATABASE", "SPRING_MONGODB_URI", "OC_MONGO_URI",
				"OPENCELIUM_MASTERKEYFILE", "OC_MASTER_KEY", "OPENCELIUM_DEPLOYMENTMODE");
		assertThat(setup.variables(new EnvironmentSnapshot(Map.of("PATH", "/usr/bin", "HOME", "/home/oc")))).isEmpty();
	}

	@Test
	void theSetupReadsTheDataDirectoryOfAVariableAsTheStartDoes() {
		// The canonical name and the form with the dash as an underscore: the start accepts both.
		for (String variable : List.of("OPENCELIUM_DATADIR", "OPENCELIUM_DATA_DIR")) {
			Map<String, String> variables = Map.of(variable, "oc-data/../oc-data", "OPENCELIUM_DEPLOYMENTMODE",
					"self-host");
			var start = new AbstractEnvironment() {
			};
			start.getPropertySources().addFirst(new SystemEnvironmentPropertySource(
					StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
					Map.<String, Object>copyOf(variables)));

			assertThat(new EnvironmentSnapshot(variables).value(SetupProperty.path(OpenCeliumProperties.DATA_DIR)))
					.contains(new EnvironmentSnapshot.Value(variable,
							OpenCeliumProperties.from(start).dataDir().toString()));
		}
	}

	@Test
	void runStopsWhenTheDeploymentModeVariableIsCloud() {
		Wizard<SetupContext> wizard = withMode("cloud");

		SetupFailedException ex = assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> wizard.run(REASON)).actual();

		assertThat(ex.exitCode()).isEqualTo(1);
		assertThat(ex.getMessage()).contains("OPENCELIUM_DEPLOYMENTMODE").contains("self-host mode only");
		assertThat(ran).isEmpty();
		assertThat(started).isFalse();
	}

	@Test
	void runRunsTheStepsWhenTheDeploymentModeVariableIsSelfHostInAnotherSpelling() {
		// The start ignores the case and _ versus -, so SELF_HOST is the self-host mode.
		OptionalInt exitCode = withMode("SELF_HOST").run(REASON);

		assertThat(exitCode).hasValue(0);
		assertThat(ran).containsExactly("first");
	}

	@Test
	void runPrintsBoxWithUrlUsernameAndPasswordWhenPortListens() {
		// The probe answers only after the start: a box before the start would show nothing.
		Wizard<SetupContext> wizard = wizard(ValueSources.typed(), admin("root", 9191),
				port -> started && port == 9191);

		OptionalInt exitCode = wizard.run(REASON);

		assertThat(exitCode).isEmpty();
		assertThat(console.output()).containsSubsequence("  -> Starting OpenCelium...", "  +-- Log in to OpenCelium ",
				"  |  URL             http://localhost:9191/login ", "  |  Admin username  root ",
				"  |  Admin password  1234 ");
	}

	@Test
	void runSaysThatAnAdminExistsWhenTheAdminStepIsSkipped() {
		// An admin exists, and its admin password can be another one than 1234.
		SetupStep<SetupContext> answers = new NamedStep<>("Web port", (context, prompter) -> {
			context.setPort(9191);
			context.filePlan().add(PlannedFile.groupReadable(tmp.resolve("config/application.yml"), "port: 1\n"));
		});

		wizard(ValueSources.typed(), answers, port -> started && port == 9191).run(REASON);

		assertThat(console.output()).containsSubsequence("  -> Starting OpenCelium...", "  +-- Log in to OpenCelium ",
				"  |  URL             http://localhost:9191/login ",
				"  |  Admin           exists in the database: log in with its ",
				"  |                  username and admin password ").doesNotContain("Admin username")
				.doesNotContain("1234");
	}

	@Test
	void runPrintsNoBoxWhenThePortDoesNotListen() {
		wizard(ValueSources.typed(), admin("root", 9191), port -> false).run(REASON);

		assertThat(started).isTrue();
		assertThat(console.output()).contains("Starting OpenCelium...").doesNotContain("Log in to OpenCelium")
				.doesNotContain("1234");
	}

	private List<SetupStep<SetupContext>> standardSteps() {
		return CoreSetup.standardSteps(new ConfigLocations(tmp, tmp.resolve("etc/opencelium")));
	}

	private Wizard<SetupContext> withMode(String mode) {
		return wizard(ValueSources.environment(Map.of("OPENCELIUM_DEPLOYMENTMODE", mode)),
				new NamedStep<>("first", (context, prompter) -> ran.add("first")), port -> false);
	}

	private Wizard<SetupContext> wizard(ValueSource values, SetupStep<SetupContext> step, IntPredicate portListens) {
		return new Wizard<>(new CoreSetup(List.of(step), portListens), new ConsolePrompter(console), values,
				environment -> started = true);
	}

	/// The answers of a full setup that matter for the login box: the port, the admin username, and a file.
	private SetupStep<SetupContext> admin(String username, int port) {
		return new NamedStep<>("Admin account", (context, prompter) -> {
			context.setPort(port);
			context.setAdminUsername(username);
			context.filePlan().add(PlannedFile.groupReadable(tmp.resolve("config/application.yml"), "port: 1\n"));
		});
	}

}
