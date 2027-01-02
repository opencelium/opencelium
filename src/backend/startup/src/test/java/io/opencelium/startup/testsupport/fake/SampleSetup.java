package io.opencelium.startup.testsupport.fake;

import java.util.List;

import io.opencelium.startup.setup.ConfigurationNames;
import io.opencelium.startup.setup.SetupApplication;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupAnswers;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupNames;
import io.opencelium.startup.setup.values.ValueSource;

/// An application with the steps of the test. It accepts each environment, and it does nothing after the start.
public record SampleSetup(SetupNames names, List<SetupStep<SetupAnswers>> steps)
		implements SetupApplication<SetupAnswers> {

	@Override
	public ConfigurationNames configuration() {
		return new ConfigurationNames(List.of(), List.of(), List.of());
	}

	@Override
	public List<String> quietLoggers() {
		return List.of();
	}

	@Override
	public SetupAnswers newAnswers(ValueSource values) {
		return new SetupAnswers(values);
	}

	@Override
	public void checkEnvironment(EnvironmentSnapshot environment) {
		// Each environment is good.
	}

	@Override
	public void afterStart(SetupAnswers answers, Prompter prompter) {
		// Nothing to show.
	}

}
