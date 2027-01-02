package io.opencelium.startup.testsupport.fake;

import java.util.Objects;
import java.util.function.BiConsumer;

import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupAnswers;
import io.opencelium.startup.setup.steps.SetupStep;

/**
 * A setup step with a fixed name whose run is a lambda of the test, so a test of the wizard loop needs no class for
 * each step. It asks no question for the setup file template and always applies.
 */
public record NamedStep<A extends SetupAnswers>(String name, BiConsumer<A, Prompter> body) implements SetupStep<A> {

	public NamedStep {
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(body, "body");
	}

	@Override
	public void run(A answers, Prompter prompter) {
		body.accept(answers, prompter);
	}

}
