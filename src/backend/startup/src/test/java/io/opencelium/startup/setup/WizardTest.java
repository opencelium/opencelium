package io.opencelium.startup.setup;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.startup.setup.exit.SetupCancelledException;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.files.PlannedFile;
import io.opencelium.startup.setup.prompt.ConsolePrompter;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupAnswers;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.SetupNames;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.SetupValue;
import io.opencelium.startup.setup.values.ValueSource;
import io.opencelium.startup.testsupport.fake.NamedStep;
import io.opencelium.startup.testsupport.fake.RecordingAction;
import io.opencelium.startup.testsupport.fake.SampleSetup;
import io.opencelium.startup.testsupport.fake.ScriptedConsoleIo;
import io.opencelium.startup.testsupport.fixture.ValueSources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

/**
 * The wizard loop: the banner first, with the names of the variables that give a value; then the steps in order,
 * skipping those that do not apply; then the planned files are written and the application starts. A cancel ends the
 * run with "nothing written" and exit code 0; a write failure ends it with exit code 1 and starts nothing.
 */
class WizardTest {

	private static final String REASON = "no configuration was found";

	@TempDir
	Path tmp;

	private final ScriptedConsoleIo console = new ScriptedConsoleIo();

	private final List<String> ran = new ArrayList<>();

	private boolean started;

	@Test
	void runAsksStepsInDeclaredOrder() {
		OptionalInt exitCode = wizard(List.of(recording("first"), recording("second"))).run(REASON);

		assertThat(exitCode).hasValue(0);
		assertThat(ran).containsExactly("first", "second");
	}

	@Test
	void runSkipsStepWhenNotApplicable() {
		SetupStep<SetupAnswers> skipped = new SetupStep<>() {
			@Override
			public String name() {
				return "Skipped";
			}

			@Override
			public boolean applicable(SetupAnswers context) {
				return false;
			}

			@Override
			public void run(SetupAnswers context, Prompter prompter) {
				ran.add("skipped");
			}
		};

		wizard(List.of(recording("first"), skipped, recording("last"))).run(REASON);

		assertThat(ran).containsExactly("first", "last");
	}

	@Test
	void runShowsTheNumberTheCountAndTheNameBeforeEachStep() {
		SetupStep<SetupAnswers> dataDir = new NamedStep<>("Data directory",
				(context, prompter) -> prompter.info("data directory ran"));
		SetupStep<SetupAnswers> port = new NamedStep<>("Web port", (context, prompter) -> prompter.info("port ran"));

		wizard(List.of(dataDir, port)).run(REASON);

		// One empty line between the banner and the first step, and before each next step.
		assertThat(console.output()).contains("Type ? for help, q to quit.\n\n  Step 1 of 2: Data directory\n  "
				+ "-".repeat(74) + "\n  data directory ran\n\n  Step 2 of 2: Web port\n  " + "-".repeat(74)
				+ "\n  port ran\n");
	}

	@Test
	void runMarksTheTitleAsSkippedWhenAStepDoesNotApply() {
		SetupStep<SetupAnswers> admin = new SetupStep<>() {
			@Override
			public String name() {
				return "Admin account";
			}

			@Override
			public boolean applicable(SetupAnswers context) {
				return false;
			}

			@Override
			public void run(SetupAnswers context, Prompter prompter) {
				ran.add("admin");
			}
		};

		wizard(List.of(recording("Master key"), admin, recording("Summary"))).run(REASON);

		// The numbers have no gap, and each title line shows the same step count.
		assertThat(console.output()).contains("\n  Step 2 of 3: Admin account (skipped)\n  " + "-".repeat(74)
				+ "\n\n  Step 3 of 3: Summary\n");
		assertThat(ran).containsExactly("Master key", "Summary");
	}

	@Test
	void runPrintsNothingWrittenAndStopsWhenStepCancels() {
		SetupStep<SetupAnswers> cancelling = new NamedStep<>("Cancelling", (context, prompter) -> {
			throw new SetupCancelledException();
		});

		OptionalInt exitCode = wizard(List.of(recording("first"), cancelling, recording("never"))).run(REASON);

		assertThat(exitCode).hasValue(0);
		assertThat(ran).containsExactly("first");
		assertThat(console.output()).contains("\n  Setup cancelled. Nothing was written.\n");
		assertThat(started).isFalse();
	}

	@Test
	void runPrintsBannerBeforeFirstQuestion() {
		console.type("");
		SetupStep<SetupAnswers> asking = new NamedStep<>("Web port",
				(context, prompter) -> prompter.text("Web port", "help", "1", value -> Optional.empty()));

		wizard(List.of(asking)).run(REASON);

		assertThat(console.output()).containsSubsequence("  OpenCelium setup (1.2.3)\n  " + "-".repeat(74),
				"  No configuration was found. Let's set up OpenCelium.",
				"  Press Enter to accept the value in [brackets]. Type ? for help, q to quit.",
				"  Web port        [1]: ");
	}

	@Test
	void runOmitsVersionWhenUnknown() {
		var names = new SetupNames("OpenCelium", "oc-app.jar", Optional.empty());

		wizard(names, ValueSources.typed(), List.of()).run("requested with setup");

		assertThat(console.output()).contains("  OpenCelium setup\n").contains("  Requested with setup. Let's set up");
	}

	@Test
	void runWritesPlanThenStartsWhenSummaryIsConfirmed() {
		Path file = tmp.resolve("config/application.yml");
		Wizard<SetupAnswers> wizard = wizard(List.of(planning(file)));

		OptionalInt exitCode = wizard.run(REASON);

		assertThat(exitCode).isEmpty();
		assertThat(file).content().isEqualTo("port: 1\n");
		assertThat(console.output()).contains("  OK Configuration written to " + tmp.resolve("config")
				+ "\n  -> Starting OpenCelium...\n");
		assertThat(started).isTrue();
		assertThat(wizard.hasWritten()).isTrue();
	}

	@Test
	void runThrowsSetupFailedAndDoesNotStartWhenWriteFails() throws IOException {
		Files.writeString(tmp.resolve("blocker"), "a file where a directory is needed");
		Path file = tmp.resolve("blocker/application.yml");
		Wizard<SetupAnswers> wizard = wizard(List.of(planning(file)));

		SetupFailedException ex = assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> wizard.run(REASON)).actual();

		// The launcher prints it on standard error, like every failure that ends the setup.
		assertThat(ex.exitCode()).isEqualTo(1);
		assertThat(ex.getMessage()).startsWith("Cannot write " + file + ": ").endsWith("\nNothing was written.");
		assertThat(console.output()).doesNotContain("Cannot write");
		assertThat(started).isFalse();
		assertThat(wizard.hasWritten()).isFalse();
	}

	@Test
	void runThrowsSetupFailedAndRemovesTheFilesWhenAnActionStopsWithAnUnexpectedException() {
		Path file = tmp.resolve("config/application.yml");
		SetupStep<SetupAnswers> planning = new NamedStep<>("Planning", (context, prompter) -> {
			context.filePlan().add(PlannedFile.groupReadable(file, "port: 1\n"));
			context.filePlan().add(new RecordingAction("confirm", new ArrayList<>()).onRun(() -> {
				throw new IllegalStateException("s3cret");
			}));
		});
		Wizard<SetupAnswers> wizard = wizard(List.of(planning));

		SetupFailedException ex = assertThatExceptionOfType(SetupFailedException.class)
				.isThrownBy(() -> wizard.run(REASON)).actual();

		assertThat(ex.exitCode()).isEqualTo(1);
		assertThat(ex.getMessage()).contains("IllegalStateException").endsWith("\nNothing was written.")
				.doesNotContain("s3cret");
		assertThat(file).doesNotExist();
		assertThat(started).isFalse();
		assertThat(wizard.hasWritten()).isFalse();
	}

	@Test
	void runPrintsNothingWrittenAndRemovesTheFilesWhenAnActionIsCancelled() {
		Path file = tmp.resolve("config/application.yml");
		SetupStep<SetupAnswers> planning = new NamedStep<>("Planning", (context, prompter) -> {
			context.filePlan().add(PlannedFile.groupReadable(file, "port: 1\n"));
			context.filePlan().add(new RecordingAction("confirm", new ArrayList<>()).onRun(() -> {
				throw new SetupCancelledException();
			}));
		});
		Wizard<SetupAnswers> wizard = wizard(List.of(planning));

		OptionalInt exitCode = wizard.run(REASON);

		assertThat(exitCode).hasValue(0);
		assertThat(file).doesNotExist();
		assertThat(console.output()).contains("\n  Setup cancelled. Nothing was written.\n")
				.doesNotContain("Configuration written");
		assertThat(started).isFalse();
		assertThat(wizard.hasWritten()).isFalse();
	}

	@Test
	void runNamesWhatStaysAndDoesNotSayNothingWrittenWhenACancelLeavesSomething() {
		SetupStep<SetupAnswers> planning = new NamedStep<>("Planning", (context, prompter) -> {
			context.filePlan().add(PlannedFile.groupReadable(tmp.resolve("config/application.yml"), "port: 1\n"));
			context.filePlan().add(new RecordingAction("key", new ArrayList<>()).onRun(() -> {
				throw new SetupCancelledException();
			}).leaves("The key stays."));
		});

		OptionalInt exitCode = wizard(List.of(planning)).run(REASON);

		assertThat(exitCode).hasValue(0);
		assertThat(console.output()).containsSubsequence("The key stays.", "\n  Setup cancelled.\n")
				.doesNotContain("Nothing was written");
	}

	@Test
	void runCountsTheFilesAsWrittenWhileAnActionRuns() {
		Path file = tmp.resolve("config/application.yml");
		List<Boolean> writtenDuringTheAction = new ArrayList<>();
		List<Wizard<SetupAnswers>> wizard = new ArrayList<>();
		SetupStep<SetupAnswers> planning = new NamedStep<>("Planning", (context, prompter) -> {
			context.filePlan().add(PlannedFile.groupReadable(file, "port: 1\n"));
			context.filePlan().add(new RecordingAction("confirm", new ArrayList<>())
					.onRun(() -> writtenDuringTheAction.add(wizard.getFirst().hasWritten())));
		});
		wizard.add(wizard(List.of(planning)));

		wizard.getFirst().run(REASON);

		// Ctrl+C at a question of an action must not say "nothing was written".
		assertThat(writtenDuringTheAction).containsExactly(true);
	}

	@Test
	void runOmitsTheKeyHintFromTheBannerWhenBatch() {
		ValueSource batch = ValueSources.file(Path.of("setup-values.yml"), Map.of(), true);

		wizard(ValueSources.NAMES, batch, List.of()).run(REASON);

		assertThat(console.output()).contains("  No configuration was found. Let's set up OpenCelium.\n")
				.doesNotContain("Press Enter");
	}

	@Test
	void runNamesTheVariablesOnTheFirstScreenWhenTheEnvironmentHasThem() {
		ValueSource environment = ValueSources.environment(Map.of("SERVER_PORT", "8080", "OPENCELIUM_DATADIR",
				"/srv/oc", "PATH", "/usr/bin"));
		SetupStep<SetupAnswers> step = new SetupStep<>() {
			@Override
			public String name() {
				return "Data directory";
			}

			@Override
			public List<SetupValue<?>> values() {
				return List.of(value("data-dir", SetupProperty.path("opencelium.data-dir")),
						value("port", SetupProperty.number("server.port")),
						value("name", SetupProperty.text("x.name")));
			}

			@Override
			public void run(SetupAnswers context, Prompter prompter) {
				ran.add("data directory");
			}
		};

		wizard(ValueSources.NAMES, environment, List.of(step)).run(REASON);

		// The names only, before the first step: a value can be a secret.
		assertThat(console.output()).contains("Type ? for help, q to quit.\n\n  Values from the environment, not asked\n"
				+ "    - OPENCELIUM_DATADIR\n    - SERVER_PORT\n\n  Step 1 of 1: Data directory\n")
				.doesNotContain("PATH").doesNotContain("8080").doesNotContain("/srv/oc");
	}

	@Test
	void runStartsNothingWhenNoStepPlannedAFile() {
		OptionalInt exitCode = wizard(List.of(recording("only"))).run(REASON);

		assertThat(exitCode).hasValue(0);
		assertThat(started).isFalse();
		assertThat(console.output()).doesNotContain("Configuration written");
	}

	private Wizard<SetupAnswers> wizard(List<SetupStep<SetupAnswers>> steps) {
		return wizard(ValueSources.NAMES, ValueSources.typed(), steps);
	}

	private Wizard<SetupAnswers> wizard(SetupNames names, ValueSource values, List<SetupStep<SetupAnswers>> steps) {
		return new Wizard<>(new SampleSetup(names, steps), new ConsolePrompter(console), values,
				environment -> started = true);
	}

	private static SetupValue<String> value(String key, SetupProperty property) {
		return SetupValue.of(key, key, "help", "", text -> Optional.empty(), Function.<String>identity())
				.property(property);
	}

	private SetupStep<SetupAnswers> recording(String name) {
		return new NamedStep<>(name, (context, prompter) -> ran.add(name));
	}

	private static SetupStep<SetupAnswers> planning(Path file) {
		return new NamedStep<>("Planning",
				(context, prompter) -> context.filePlan().add(PlannedFile.groupReadable(file, "port: 1\n")));
	}

}
