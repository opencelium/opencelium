package io.opencelium.startup.setup;

import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;
import java.util.SequencedMap;
import java.util.function.Consumer;

import io.opencelium.startup.setup.exit.SetupCancelledException;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.files.FilePlan;
import io.opencelium.startup.setup.files.FilePlanWriter;
import io.opencelium.startup.setup.files.SetupWriteException;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupAnswers;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.SetupNames;
import io.opencelium.startup.setup.values.ValueSource;

public final class Wizard<A extends SetupAnswers> {

	private static final String SKIPPED = " (skipped)";

	private final SetupApplication<A> application;

	private final Prompter prompter;

	private final ValueSource values;

	private final Consumer<SequencedMap<String, String>> start;

	private volatile boolean written;

	public Wizard(SetupApplication<A> application, Prompter prompter, ValueSource values,
			Consumer<SequencedMap<String, String>> start) {
		this.application = Objects.requireNonNull(application, "application");
		this.prompter = Objects.requireNonNull(prompter, "prompter");
		this.values = Objects.requireNonNull(values, "values");
		this.start = Objects.requireNonNull(start, "start");
	}

	public OptionalInt run(String reason) {
		written = false;
		printBanner(reason);
		printVariables();
		application.checkEnvironment(values.environment());
		List<SetupStep<A>> steps = application.steps();
		A answers = application.newAnswers(values);
		try {
			for (int i = 0; i < steps.size(); i++) {
				SetupStep<A> step = steps.get(i);
				boolean applicable = step.applicable(answers);
				prompter.step(i + 1, steps.size(), applicable ? step.name() : step.name() + SKIPPED);
				if (applicable) {
					step.run(answers, prompter);
				}
			}
		}
		catch (SetupCancelledException ex) {
			prompter.print("");
			prompter.info(ex.getMessage());
			return OptionalInt.of(0);
		}
		FilePlan plan = answers.filePlan();
		if (plan.isEmpty()) {
			return OptionalInt.of(0);
		}
		try {
			// Written from the moment the files are in place: a Ctrl+C at a question of an action leaves them there.
			new FilePlanWriter(prompter::info).write(plan, () -> written = true);
		}
		catch (SetupWriteException ex) {
			written = false;
			throw SetupFailedException.failure(ex.getMessage(), ex.rollbackReport());
		}
		catch (SetupCancelledException ex) {
			written = false;
			prompter.print("");
			prompter.info(ex.getMessage());
			return OptionalInt.of(0);
		}
		prompter.print("");
		prompter.success("Configuration written to " + plan.files().getFirst().path().getParent());
		application.beforeStart(answers, prompter);
		prompter.progress("Starting " + application.names().product() + "...");
		prompter.print("");
		// This process does not have the entries of the new env file in its environment.
		start.accept(answers.environment());
		application.afterStart(answers, prompter);
		return OptionalInt.empty();
	}

	public boolean hasWritten() {
		return written;
	}

	private void printBanner(String reason) {
		prompter.print("");
		SetupNames names = application.names();
		prompter.title(names.product() + " setup" + names.version().map(version -> " (" + version + ")").orElse(""));
		String opening = sentence(reason) + " Let's set up " + names.product() + ".";
		if (values.batch()) {
			prompter.info(opening);
		}
		else {
			prompter.info(opening, "Press Enter to accept the value in [brackets]. Type ? for help, q to quit.");
		}
	}

	private void printVariables() {
		List<String> names = application.variables(values.environment());
		if (!names.isEmpty()) {
			prompter.print("");
			prompter.list("Values from the environment, not asked", names);
		}
	}

	private static String sentence(String reason) {
		return Character.toUpperCase(reason.charAt(0)) + reason.substring(1) + ".";
	}

}
