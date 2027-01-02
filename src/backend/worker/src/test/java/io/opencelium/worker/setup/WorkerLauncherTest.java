package io.opencelium.worker.setup;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import io.opencelium.startup.setup.LaunchDecision;
import io.opencelium.startup.setup.LaunchDecision.Kind;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.worker.testsupport.WorkerSetupRun;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/// What the start of `oc-worker.jar` does first: the setup or the worker. The rules that each application has are in the
/// test of the launcher with the setup of core.
@ExtendWith(OutputCaptureExtension.class)
class WorkerLauncherTest {

	@TempDir
	Path tmp;

	private WorkerSetupRun setup;

	@BeforeEach
	void aTerminalWithoutAConfiguration() {
		setup = new WorkerSetupRun(tmp);
	}

	@Test
	void launchOpensTheFirstQuestionWhenATerminalHasNoConfiguration() {
		OptionalInt exitCode = setup.launch();

		// The input ends at the first question, which cancels the setup.
		assertThat(exitCode).hasValue(0);
		assertThat(setup.screen()).containsSubsequence("No configuration was found.", "Step 1 of ", ": Worker\n",
				"Setup cancelled. Nothing was written.");
		assertThat(setup.startArguments()).as("a start of the worker").isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "OC_BROKER_PASSWORD", "SPRING_RABBITMQ_HOST", "SPRING_RABBITMQ_PASSWORD",
			"SPRING_RABBITMQ_SSL_ENABLED", "OPENCELIUM_DATADIR", "OPENCELIUM_WORKER_NAME" })
	void decideStartsTheWorkerWhenATerminalHasAVariableThatIsAConfiguration(String variable) {
		setup.variables(Map.of(variable, "x"));

		LaunchDecision decision = setup.launcher().decide();

		assertThat(decision.kind()).isEqualTo(Kind.BOOT);
		assertThat(decision.reason()).isEqualTo(variable + " is set");
	}

	@ParameterizedTest
	@ValueSource(strings = { "OC_BROKER_PASSWORD", "SPRING_RABBITMQ_HOST", "OPENCELIUM_WORKER_NAME" })
	void launchStartsTheWorkerWithoutAQuestionWhenAContainerHasOnlyVariables(String variable) {
		setup.withoutATerminal().variables(Map.of(variable, "x"));

		OptionalInt exitCode = setup.launch();

		assertThat(exitCode).isEmpty();
		assertThat(setup.startArguments()).hasValue(List.of());
		assertThat(setup.screen()).isEmpty();
	}

	/// On the host of core, the variables of core do not configure a worker.
	@ParameterizedTest
	@ValueSource(strings = { "OC_MONGO_URI", "SPRING_MONGODB_URI", "SERVER_PORT", "SPRING_PROFILES_ACTIVE" })
	void decideOpensTheSetupWhenATerminalHasOnlyAVariableThatIsNoConfigurationOfAWorker(String variable) {
		setup.variables(Map.of(variable, "x"));

		assertThat(setup.launcher().decide().kind()).isEqualTo(Kind.WIZARD);
	}

	@Test
	void decideOpensTheSetupWhenTheUserAsksForItWithAConfiguration() {
		setup.variables(Map.of("SPRING_RABBITMQ_HOST", "rabbit.internal"));

		assertThat(setup.launcher().decide("setup").kind()).isEqualTo(Kind.WIZARD);
	}

	@Test
	void laterStartAsksNothingWhenTheSetupWroteTheFiles() {
		setup.type(List.of("worker-1", tmp.resolve("data").toString(), "rabbit.internal", "n", "", "", "oc-worker",
				"Pw-" + UUID.randomUUID(), "y"));
		setup.launch();
		String screenOfTheSetup = setup.screen();

		OptionalInt exitCode = setup.launch();

		assertThat(exitCode).isEmpty();
		assertThat(setup.ymlFile()).exists();
		assertThat(setup.startArguments()).hasValue(List.of());
		assertThat(setup.screen()).isEqualTo(screenOfTheSetup);
	}

	/// The setup would write the typed password, but the first start would use the argument.
	@Test
	void decideStartsTheWorkerWhenTheBrokerPasswordIsAnArgument() {
		String password = "Pw-" + UUID.randomUUID();

		LaunchDecision decision = setup.launcher().decide("--OC_BROKER_PASSWORD=" + password);

		assertThat(decision.kind()).isEqualTo(Kind.BOOT);
		assertThat(decision.reason()).isEqualTo("OC_BROKER_PASSWORD is set");
	}

	/// Each system user of the host can read an argument.
	@ParameterizedTest
	@ValueSource(strings = { "OC_BROKER_PASSWORD", "spring.rabbitmq.password" })
	void decideRefusesTheBrokerPasswordAsAnArgumentOfTheSetup(String name) {
		String password = "Pw-" + UUID.randomUUID();

		assertThatExceptionOfType(SetupFailedException.class)
			.isThrownBy(() -> setup.launcher().decide("setup", "--" + name + "=" + password))
			.withMessageContaining("not --" + name)
			.withMessageNotContaining(password)
			.satisfies(refused -> assertThat(refused.exitCode()).isEqualTo(2));
	}

	@Test
	void launcherOfThisHostPrintsTheTemplateOfAWorker(CapturedOutput output) {
		List<String> started = new ArrayList<>();

		OptionalInt exitCode = WorkerSetup.launcher().launch(new String[] { "setup", "--template" },
				arguments -> started.add("the worker"));

		assertThat(exitCode).hasValue(0);
		assertThat(started).isEmpty();
		assertThat(output.getOut()).contains("java -jar oc-worker.jar setup --file").contains("\nworker-name: ");
	}

	/// The password has no key, so that nobody writes it into a file that the group can read.
	@Test
	void launchRefusesASetupFileWithTheBrokerPassword() throws Exception {
		String password = "Pw-" + UUID.randomUUID();
		Path file = Files.writeString(tmp.resolve("worker-setup.yml"), "broker-password: " + password + "\n");

		OptionalInt exitCode = setup.launch("setup", "--file", file.toString());

		assertThat(exitCode).hasValue(1);
		assertThat(setup.standardError()).contains("Unknown key 'broker-password'").doesNotContain(password);
		assertThat(setup.configDirectory()).doesNotExist();
	}

}
