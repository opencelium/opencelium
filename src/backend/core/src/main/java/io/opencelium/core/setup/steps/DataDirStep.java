package io.opencelium.core.setup.steps;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import io.opencelium.startup.DataDirDefaults;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.DataDirectoryValue;
import io.opencelium.startup.setup.values.SetupValue;

public final class DataDirStep implements SetupStep<SetupContext> {

	private static final String HELP = """
			Where OpenCelium keeps its local state, for example the master key.
			On Linux the usual place is /var/lib/opencelium. The directory must be writable by the user that runs
			OpenCelium; it is made at the first start.""";

	private final Path defaultDir;

	private final Path home;

	public DataDirStep() {
		this(DataDirDefaults.forThisHost().resolve(), Path.of(System.getProperty("user.home")));
	}

	DataDirStep(Path defaultDir, Path home) {
		this.defaultDir = Objects.requireNonNull(defaultDir, "defaultDir");
		this.home = Objects.requireNonNull(home, "home");
	}

	@Override
	public String name() {
		return "Data directory";
	}

	@Override
	public List<SetupValue<?>> values() {
		return List.of(dataDir());
	}

	private SetupValue<Path> dataDir() {
		return DataDirectoryValue.of(HELP, defaultDir, home);
	}

	@Override
	public void run(SetupContext context, Prompter prompter) {
		context.setDataDir(context.ask(dataDir(), prompter));
	}

	Optional<String> check(String value) {
		return dataDir().check().apply(value);
	}

}
