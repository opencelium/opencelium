package io.opencelium.core.setup.steps;

import java.util.List;

import io.opencelium.core.setup.prompt.Prompter;
import io.opencelium.core.setup.values.Question;

public interface SetupStep {

	String name();

	default boolean applicable(SetupContext context) {
		return true;
	}

	default List<Question> questions() {
		return List.of();
	}

	void run(SetupContext context, Prompter prompter);

}
