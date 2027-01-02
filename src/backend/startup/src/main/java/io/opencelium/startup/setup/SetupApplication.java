package io.opencelium.startup.setup;

import java.util.List;

import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupAnswers;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupNames;
import io.opencelium.startup.setup.values.ValueSource;

public interface SetupApplication<A extends SetupAnswers> {

	SetupNames names();

	ConfigurationNames configuration();

	/// Loggers of a library that the steps use. Before Spring configures the logs, they would write over the dialogue.
	List<String> quietLoggers();

	List<SetupStep<A>> steps();

	A newAnswers(ValueSource values);

	default List<String> variables(EnvironmentSnapshot environment) {
		return steps().stream().flatMap(step -> step.variables(environment).stream()).toList();
	}

	/// Stops the setup before the first step when the environment has a value that the setup cannot install.
	void checkEnvironment(EnvironmentSnapshot environment);

	/// Each system user of the host can read an argument. Without the entries, the start reads them from the env file.
	default boolean givesEnvEntriesAsArguments() {
		return true;
	}

	/// Runs when the files are written, before the start.
	default void beforeStart(A answers, Prompter prompter) {
	}

	void afterStart(A answers, Prompter prompter);

}
