package io.opencelium.worker.setup;

import java.util.List;

import io.opencelium.startup.setup.ConfigurationNames;
import io.opencelium.startup.setup.SetupApplication;
import io.opencelium.startup.setup.SetupLauncher;
import io.opencelium.startup.setup.files.ConfigLocations;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupNames;
import io.opencelium.startup.setup.values.ValueSource;

public final class WorkerSetup implements SetupApplication<WorkerAnswers> {

	public WorkerSetup(ConfigLocations locations) {
		throw new UnsupportedOperationException();
	}

	public static SetupLauncher<WorkerAnswers> launcher() {
		throw new UnsupportedOperationException();
	}

	@Override
	public SetupNames names() {
		throw new UnsupportedOperationException();
	}

	@Override
	public ConfigurationNames configuration() {
		throw new UnsupportedOperationException();
	}

	@Override
	public List<String> quietLoggers() {
		throw new UnsupportedOperationException();
	}

	@Override
	public List<SetupStep<WorkerAnswers>> steps() {
		throw new UnsupportedOperationException();
	}

	@Override
	public WorkerAnswers newAnswers(ValueSource values) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void checkEnvironment(EnvironmentSnapshot environment) {
		throw new UnsupportedOperationException();
	}

	@Override
	public void afterStart(WorkerAnswers answers, Prompter prompter) {
		throw new UnsupportedOperationException();
	}

}
