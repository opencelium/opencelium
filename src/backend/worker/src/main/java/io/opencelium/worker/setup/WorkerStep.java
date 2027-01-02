package io.opencelium.worker.setup;

import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.List;

import io.opencelium.startup.DataDirDefaults;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.DataDirectoryValue;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.SetupValue;
import io.opencelium.worker.config.BootstrapProperties;

final class WorkerStep implements SetupStep<WorkerAnswers> {

	private static final String NAME_HELP = "The name of this worker in the worker list.";

	private static final String DATA_DIRECTORY_HELP = """
			Where the worker keeps its local state, for example its keys. Each worker needs its own directory.
			On Linux the usual place is /var/lib/opencelium-worker. The directory must be writable by the user that
			runs the worker; it is made at the first start.""";

	private final Path defaultDataDirectory = DataDirDefaults.forThisHost(BootstrapProperties.LINUX_DATA_DIRECTORY)
			.resolve();

	private final Path home = Path.of(System.getProperty("user.home"));

	@Override
	public String name() {
		return "Worker";
	}

	@Override
	public List<SetupValue<?>> values() {
		return List.of(workerName(), dataDirectory());
	}

	@Override
	public void run(WorkerAnswers answers, Prompter prompter) {
		answers.setName(answers.ask(workerName(), prompter));
		answers.ask(dataDirectory(), prompter);
	}

	private SetupValue<String> workerName() {
		return SetupValue.checked("worker-name", "Worker name", NAME_HELP, hostNameOrNone(), BootstrapProperties::name)
				.property(SetupProperty.text(BootstrapProperties.NAME));
	}

	private SetupValue<Path> dataDirectory() {
		return DataDirectoryValue.of(DATA_DIRECTORY_HELP, defaultDataDirectory, home);
	}

	/// Without a host name, the user types the worker name.
	private static String hostNameOrNone() {
		try {
			return BootstrapProperties.hostName();
		}
		catch (UncheckedIOException ex) {
			return "";
		}
	}

}
