package io.opencelium.startup.setup.steps;

import java.util.List;
import java.util.Optional;

import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupValue;

public interface SetupStep<A extends SetupAnswers> {

	String name();

	default boolean applicable(A answers) {
		return true;
	}

	/** The values that a setup file can give to this step. */
	default List<SetupValue<?>> values() {
		return List.of();
	}

	/** The variables that answer a question of this step. */
	default List<String> variables(EnvironmentSnapshot environment) {
		return values().stream().flatMap(value -> value.property().stream())
				.map(property -> environment.variableOf(property.name())).flatMap(Optional::stream).toList();
	}

	void run(A answers, Prompter prompter);

}
