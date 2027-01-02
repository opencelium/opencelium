package io.opencelium.worker.testsupport;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Properties;
import java.util.function.Consumer;

import io.opencelium.startup.setup.SetupLauncher;
import io.opencelium.startup.setup.files.ConfigLocations;
import io.opencelium.startup.testsupport.fake.ScriptedConsoleIo;
import io.opencelium.worker.setup.WorkerAnswers;
import io.opencelium.worker.setup.WorkerSetup;

/// The start of the jar in a directory of the test, with a scripted terminal. No variable of the shell, no system property
/// and no file of this computer counts.
public final class WorkerSetupRun {

	private final Path workingDir;

	private final ScriptedConsoleIo console = new ScriptedConsoleIo();

	private final Map<String, String> environment = new HashMap<>();

	private final StringWriter out = new StringWriter();

	private final StringWriter err = new StringWriter();

	private boolean terminal = true;

	private Optional<List<String>> startArguments = Optional.empty();

	public WorkerSetupRun(Path workingDir) {
		this.workingDir = workingDir;
	}

	public WorkerSetupRun withoutATerminal() {
		terminal = false;
		return this;
	}

	public WorkerSetupRun variables(Map<String, String> variables) {
		environment.putAll(variables);
		return this;
	}

	public WorkerSetupRun type(List<String> lines) {
		console.type(lines.toArray(String[]::new));
		return this;
	}

	public SetupLauncher<WorkerAnswers> launcher() {
		var locations = new ConfigLocations(workingDir, workingDir.resolve("etc/opencelium-worker"));
		return new SetupLauncher<>(() -> terminal, environment, new Properties(), locations, new WorkerSetup(locations),
				console, new PrintWriter(out, true), new PrintWriter(err, true));
	}

	/// The worker does not start: the run only keeps the arguments of the start.
	public OptionalInt launch(String... args) {
		return launch(arguments -> {
		}, args);
	}

	public OptionalInt launch(Consumer<String[]> start, String... args) {
		startArguments = Optional.empty();
		return launcher().launch(args, arguments -> {
			startArguments = Optional.of(List.of(arguments));
			start.accept(arguments);
		});
	}

	/// Empty when the last launch started no worker.
	public Optional<List<String>> startArguments() {
		return startArguments;
	}

	public String screen() {
		return console.output();
	}

	/// The answers that a terminal does not show while the user types them.
	public List<String> hiddenAnswers() {
		return console.linesWithoutEcho();
	}

	public String standardOutput() {
		return out.toString();
	}

	public String standardError() {
		return err.toString();
	}

	public Path configDirectory() {
		return workingDir.resolve("config");
	}

	public Path ymlFile() {
		return configDirectory().resolve("application.yml");
	}

	public Path envFile() {
		return configDirectory().resolve("opencelium.env");
	}

}
