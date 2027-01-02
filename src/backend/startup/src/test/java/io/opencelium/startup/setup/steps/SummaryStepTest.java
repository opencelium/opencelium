package io.opencelium.startup.setup.steps;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.opencelium.startup.setup.exit.SetupCancelledException;
import io.opencelium.startup.setup.files.ConfigLocations;
import io.opencelium.startup.setup.files.PlannedFile;
import io.opencelium.startup.setup.prompt.ConsolePrompter;
import io.opencelium.startup.setup.values.Answer;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.testsupport.fake.RecordingAction;
import io.opencelium.startup.testsupport.fake.ScriptedConsoleIo;
import io.opencelium.startup.testsupport.fixture.ValueSources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The summary: the answers in a box (the mode always self-host, the MongoDB URI without its password), the files
 * that will be written as a list, the actions after the write with the start last, and the question whether to write
 * the files. Yes plans application.yml and the env file, with the entries of the env file; no cancels the setup. A
 * value from the environment shows its variable, the summary tells to keep each such variable, and no file holds the
 * value: a MongoDB connection of {@code SPRING_MONGODB_} variables gets no line, and one of {@code OC_MONGO_URI}
 * keeps only the placeholder.
 */
class SummaryStepTest {

	private static final SetupProperty MODE = SetupProperty.text("opencelium.deployment-mode");

	private static final SetupProperty DATA_DIR = SetupProperty.path("opencelium.data-dir");

	private static final SetupProperty PORT = SetupProperty.number("server.port");

	private static final SetupProperty MONGODB_URI = SetupProperty.secret("spring.mongodb.uri", "OC_MONGO_URI");

	private static final SetupProperty MASTER_KEY_FILE = SetupProperty.path("opencelium.master-key-file");

	private static final String LOCAL_URI = "mongodb://localhost:27017/opencelium";

	@TempDir
	Path workingDir;

	private final ScriptedConsoleIo console = new ScriptedConsoleIo();

	private final SetupAnswers context = new SetupAnswers(ValueSources.typed());

	@Test
	void runPrintsModeDataDirectoryAndPortInABox() {
		answered();
		console.type("");

		step().run(context, new ConsolePrompter(console));

		assertThat(console.output()).containsSubsequence("  +-- Your answers --",
				"  |  Mode" + " ".repeat(12) + "self-host", "  |  Data directory  /srv/oc", "  |  Web port        9090",
				"  +--");
	}

	@Test
	void runNamesTheFilesAndMarksTheOneThatExists() throws IOException {
		answered();
		Files.createDirectories(workingDir.resolve("config"));
		Files.writeString(workingDir.resolve("config/application.yml"), "old");
		console.type("");

		step().run(context, new ConsolePrompter(console));

		assertThat(console.output()).containsSubsequence("  Files to write",
				"    - " + workingDir.resolve("config/application.yml") + "   (replaces the file that exists)",
				"    - " + workingDir.resolve("config/opencelium.env") + "\n",
				"  Write the files? [Y/n]: ");
	}

	@Test
	void runAsksToWriteTheFilesWithoutTheStart() {
		answered();
		console.type("y");

		step().run(context, new ConsolePrompter(console));

		assertThat(console.output()).contains("\n  Write the files? [Y/n]: ")
				.doesNotContain("start OpenCelium?");
	}

	@Test
	void runListsTheStartAfterThePlannedActionsWhenAStepPlannedAnAction() {
		answered();
		context.filePlan().add(new RecordingAction("Write a new master key", new ArrayList<>()));
		console.type("y");

		step().run(context, new ConsolePrompter(console));

		assertThat(console.output()).contains("  After the write\n    - Write a new master key\n"
				+ "    - Start OpenCelium\n\n  Write the files? [Y/n]: ");
	}

	@Test
	void runListsTheStartAfterTheWriteWhenNoStepPlannedAnAction() {
		answered();
		console.type("y");

		step().run(context, new ConsolePrompter(console));

		assertThat(console.output())
				.contains("  After the write\n    - Start OpenCelium\n\n  Write the files? [Y/n]: ");
	}

	@Test
	void runAddsYmlAndEnvToPlanWhenConfirmed() {
		answered();
		console.type("y");

		step().run(context, new ConsolePrompter(console));

		assertThat(context.filePlan().files()).extracting(PlannedFile::path, PlannedFile::permissions)
				.containsExactly(tuple(workingDir.resolve("config/application.yml"), PlannedFile.GROUP_READABLE),
						tuple(workingDir.resolve("config/opencelium.env"), PlannedFile.OWNER_ONLY));
		assertThat(context.filePlan().files().get(0).content()).contains("port: 9090")
				.contains("deployment-mode: self-host").contains("data-dir: /srv/oc");
		assertThat(context.filePlan().files().get(1).content()).startsWith("# Written by OpenCelium setup.");
	}

	@Test
	void runPlansTheFilesWithoutAskingWhenBatch() {
		var batch = new SetupAnswers(ValueSources.file(Path.of("a.yml"), Map.of(), true));
		answer(batch, "9090");

		step().run(batch, new ConsolePrompter(console));

		assertThat(batch.filePlan().files()).hasSize(2);
		assertThat(console.output()).contains("  Write the files? yes   (batch)")
				.doesNotContain("[Y/n]");
	}

	@Test
	void runPutsTheWholeUriIntoTheEnvFileAndItsPlaceholderIntoTheYmlFile() {
		answered();
		context.add(Answer.given("MongoDB", "mongodb://oc:****@db.example/opencelium?authSource=admin", MONGODB_URI,
				"mongodb://oc:s3cr%40t@db.example/opencelium?authSource=admin"));
		console.type("y");

		step().run(context, new ConsolePrompter(console));

		assertThat(console.output()).contains("  |  MongoDB         mongodb://oc:****@db.example/opencelium")
				.doesNotContain("s3cr");
		assertThat(context.filePlan().files().get(0).content()).contains("uri: ${OC_MONGO_URI}\n")
				.doesNotContain("s3cr").doesNotContain("db.example");
		// The percent-encoding stays as typed.
		assertThat(context.filePlan().files().get(1).content())
				.endsWith("\nOC_MONGO_URI=\"mongodb://oc:s3cr%40t@db.example/opencelium?authSource=admin\"\n");
		// The start in the wizard process gets the entries of the env file as its arguments.
		assertThat(context.environment())
				.containsEntry("OC_MONGO_URI", "mongodb://oc:s3cr%40t@db.example/opencelium?authSource=admin");
	}

	@Test
	void runThrowsSetupCancelledWhenDeclined() {
		answered();
		console.type("n");

		assertThatExceptionOfType(SetupCancelledException.class)
				.isThrownBy(() -> step().run(context, new ConsolePrompter(console)));

		assertThat(context.filePlan().isEmpty()).isTrue();
	}

	@Test
	void runShowsWhereTheMasterKeyComesFrom() {
		answered();
		context.add(Answer.given("Master key", "the key file /keys/master.key", MASTER_KEY_FILE, "/keys/master.key"));
		console.type("");

		step().run(context, new ConsolePrompter(console));

		assertThat(console.output()).contains("  |  Master key      the key file /keys/master.key");
	}

	@Test
	void runPutsTheKeyFileIntoApplicationYml() {
		answered();
		context.add(Answer.given("Master key", "the key file /keys/master.key", MASTER_KEY_FILE, "/keys/master.key"));
		console.type("");

		step().run(context, new ConsolePrompter(console));

		assertThat(context.filePlan().files()).filteredOn(file -> file.path().endsWith("application.yml"))
				.singleElement().satisfies(file -> assertThat(file.content())
						.contains("master-key-file: /keys/master.key"));
	}

	@Test
	void runTellsToKeepTheVariablesWhenValuesComeFromTheEnvironment() {
		SetupAnswers fromVariables = answeredFrom(Map.of("SERVER_PORT", "8080", "OPENCELIUM_DATADIR", "/srv/oc"));
		console.type("y");

		step().run(fromVariables, new ConsolePrompter(console));

		// A later start without a variable takes the default, not the value that the box shows.
		assertThat(console.output()).containsSubsequence("  |  Data directory  /srv/oc   (from OPENCELIUM_DATADIR)",
				"  |  Web port        8080   (from SERVER_PORT)", "  +--",
				"  Keep these variables for each later start: OPENCELIUM_DATADIR, SERVER_PORT.\n"
						+ "  Set them in the shell or in the environment of the service. A later start\n"
						+ "  without a variable uses the default, not the value above.\n",
				"  Write the files? [Y/n]: ");
	}

	@Test
	void runPlansNoLineAndNoEntryForTheValuesFromTheEnvironment() {
		SetupAnswers fromVariables = answeredFrom(Map.of("OPENCELIUM_DEPLOYMENTMODE", "self-host", "SERVER_PORT",
				"8080", "OPENCELIUM_DATADIR", "/srv/oc"));
		console.type("y");

		step().run(fromVariables, new ConsolePrompter(console));

		// The environment stays the only source: a copy in a file would apply when the variable is gone.
		assertThat(console.output()).contains("  |  Mode            self-host   (from OPENCELIUM_DEPLOYMENTMODE)");
		assertThat(fromVariables.filePlan().files().get(0).content()).doesNotContain("port:")
				.doesNotContain("data-dir:").doesNotContain("deployment-mode:").contains("uri: ${OC_MONGO_URI}\n");
		assertThat(fromVariables.environment()).containsOnlyKeys("OC_MONGO_URI");
	}

	@Test
	void runWritesNoMongoLineAndNoEnvEntryWhenTheUriComesFromTheVariable() {
		SetupAnswers fromVariables = connectedFrom("SPRING_MONGODB_URI", "mongodb://oc:****@db.example/oc_variable");
		console.type("y");

		step().run(fromVariables, new ConsolePrompter(console));

		// The variable gives the property itself: a line or an entry would apply at a later start without it.
		assertThat(fromVariables.filePlan().files().get(0).content()).doesNotContain("mongodb")
				.doesNotContain("OC_MONGO_URI");
		assertThat(fromVariables.filePlan().files().get(1).content()).doesNotContain("OC_MONGO_URI");
		assertThat(fromVariables.environment()).isEmpty();
		assertThat(console.output()).contains("mongodb://oc:****@db.example/oc_variable   (from SPRING_MONGODB_URI)",
				"Keep these variables for each later start: SPRING_MONGODB_URI.");
	}

	@Test
	void runKeepsThePlaceholderWithoutEntryWhenOcMongoUriIsSet() {
		SetupAnswers fromVariables = connectedFrom("OC_MONGO_URI", "mongodb://db.example/oc_placeholder");
		console.type("y");

		step().run(fromVariables, new ConsolePrompter(console));

		// The variable gives the value of the placeholder, so the line stays, and the env file holds no copy.
		assertThat(fromVariables.filePlan().files().get(0).content()).contains("uri: ${OC_MONGO_URI}\n");
		assertThat(fromVariables.filePlan().files().get(1).content()).doesNotContain("OC_MONGO_URI");
		assertThat(fromVariables.environment()).isEmpty();
		assertThat(console.output()).contains("(from OC_MONGO_URI)",
				"Keep these variables for each later start: OC_MONGO_URI.",
				"without OC_MONGO_URI stops, because application.yml refers to it.").doesNotContain("uses the default");
	}

	@Test
	void runWritesTheEnvFileWithTheHeaderOnlyWhenNoEntryIsLeft() {
		SetupAnswers fromVariables = connectedFrom("SPRING_MONGODB_URI", "mongodb://db.example/oc_variable");
		fromVariables.add(Answer.inNoFile("Master key", "the variable OC_MASTER_KEY", List.of("OC_MASTER_KEY")));
		console.type("y");

		step().run(fromVariables, new ConsolePrompter(console));

		// systemd needs the file that EnvironmentFile names, and the new file replaces an old OC_MONGO_URI.
		assertThat(fromVariables.filePlan().files().get(1).path()).hasFileName("opencelium.env");
		assertThat(fromVariables.filePlan().files().get(1).content().lines()).singleElement().asString()
				.startsWith("# ");
		assertThat(console.output()).contains("Keep these variables for each later start: SPRING_MONGODB_URI,"
				+ " OC_MASTER_KEY.");
	}

	/** The answers of the earlier steps, with a MongoDB connection that {@code variable} gives. */
	private static SetupAnswers connectedFrom(String variable, String shownUri) {
		var fromVariables = new SetupAnswers(ValueSources.typed());
		answer(fromVariables, "9090");
		fromVariables.add(Answer.fromEnvironment("MongoDB", shownUri, MONGODB_URI, List.of(variable)));
		return fromVariables;
	}

	/** The answers of the earlier steps, with the setup environment that gives some of them. */
	private static SetupAnswers answeredFrom(Map<String, String> variables) {
		var fromVariables = new SetupAnswers(ValueSources.environment(variables));
		answer(fromVariables, "8080");
		return fromVariables;
	}

	private void answered() {
		answer(context, "9090");
	}

	private static void answer(SetupAnswers answers, String port) {
		answers.add("Mode", "self-host", MODE, "self-host");
		answers.add("Data directory", "/srv/oc", DATA_DIR, "/srv/oc");
		answers.add("Web port", port, PORT, port);
		answers.add(Answer.given("MongoDB", LOCAL_URI, MONGODB_URI, LOCAL_URI));
	}

	private SummaryStep<SetupAnswers> step() {
		return new SummaryStep<>(ValueSources.NAMES,
				new ConfigLocations(workingDir, workingDir.resolve("etc/opencelium")));
	}

}
