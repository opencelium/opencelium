package io.opencelium.core.setup.values;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import io.opencelium.core.setup.exit.SetupFailedException;
import io.opencelium.core.setup.prompt.Prompter;

public final class ValueSource {

	public static final ValueSource PROMPTED = new ValueSource(SetupValues.NONE, Optional.empty(), false);

	private static final String BATCH_REMARK = "batch";

	private final SetupValues values;

	private final Optional<Path> file;

	private final boolean batch;

	private final EnvironmentSnapshot environment;

	public ValueSource(SetupValues values, Optional<Path> file, boolean batch) {
		this(values, file, batch, EnvironmentSnapshot.NONE);
	}

	public ValueSource(SetupValues values, Optional<Path> file, boolean batch, EnvironmentSnapshot environment) {
		this.values = Objects.requireNonNull(values, "values");
		this.file = Objects.requireNonNull(file, "file");
		this.batch = batch;
		this.environment = Objects.requireNonNull(environment, "environment");
	}

	public boolean batch() {
		return batch;
	}

	public EnvironmentSnapshot environment() {
		return environment;
	}

	public String text(Question question, Function<String, Optional<String>> validator, Prompter prompter) {
		return text(question, validator, Function.identity(), prompter);
	}

	public String text(Question question, Function<String, Optional<String>> validator, Function<String, ?> value,
			Prompter prompter) {
		Optional<EnvironmentSnapshot.Value> fromEnvironment = question.key().property().flatMap(environment::value);
		if (fromEnvironment.isPresent()) {
			return fromEnvironment(question, fromEnvironment.get(), validator, value, prompter);
		}
		return given(question, validator, UnaryOperator.identity(), prompter)
				.orElseGet(() -> prompter.text(question.label(), question.help(), question.defaultValue(), validator));
	}

	private String fromEnvironment(Question question, EnvironmentSnapshot.Value variable,
			Function<String, Optional<String>> validator, Function<String, ?> value, Prompter prompter) {
		String name = variable.variable();
		Optional<String> problem = validator.apply(variable.text());
		if (problem.isPresent()) {
			throw badVariable(List.of(name), problem.get());
		}
		Optional<String> fromFile = values.get(question.key());
		if (fromFile.isPresent()) {
			Optional<String> fileProblem = validator.apply(fromFile.get());
			if (fileProblem.isPresent()) {
				throw badFileValue(question.key(), fileProblem.get());
			}
			if (!value.apply(fromFile.get()).equals(value.apply(variable.text()))) {
				throw different(question.key(), List.of(name));
			}
		}
		prompter.answered(question.label(), variable.text(), "from the environment: " + name);
		return variable.text();
	}

	public Optional<String> fromFile(ValueKey key) {
		return values.get(key);
	}

	/** The caller must not quote a secret in {@code problem}. */
	public static SetupFailedException badVariable(List<String> variables, String problem) {
		String advice = repairOrRemove(variables);
		return SetupFailedException.failure("Bad value: " + String.join(", ", variables) + " in the environment: "
				+ problem, Character.toUpperCase(advice.charAt(0)) + advice.substring(1));
	}

	public static String repairOrRemove(List<String> variables) {
		String names = String.join(", ", variables);
		return variables.size() == 1
				? "repair the value of " + names + ", or remove the variable. Each start reads it, so the setup does"
						+ " not ask again."
				: "repair the values of " + names + ", or remove the variables. Each start reads them, so the setup"
						+ " does not ask again.";
	}

	/** The caller must not quote a secret in {@code problem}. */
	public SetupFailedException badFileValue(ValueKey key, String problem) {
		return SetupFailedException.failure("Bad value: " + key.word() + inFile() + ": " + problem);
	}

	/** The message has no value: either one can hold a secret. */
	public SetupFailedException different(ValueKey key, List<String> variables) {
		return SetupFailedException.failure("Different values: " + key.word() + inFile() + " and the variable"
				+ (variables.size() == 1 ? " " : "s ") + String.join(", ", variables) + ".",
				"Remove one of them, or give both the same value.");
	}

	public Optional<String> given(Question question, Function<String, Optional<String>> validator,
			UnaryOperator<String> shown, Prompter prompter) {
		String key = question.key().word();
		Optional<String> given = values.get(question.key());
		if (given.isPresent()) {
			String value = given.get();
			Optional<String> problem = validator.apply(value);
			if (problem.isPresent()) {
				throw badFileValue(question.key(), problem.get());
			}
			prompter.answered(question.label(), shown.apply(value), "from " + file.map(Path::toString)
					.orElse("the setup file"));
			return given;
		}
		if (batch) {
			throw SetupFailedException.failure("Missing value: " + key + inFile(), SetupFile.TEMPLATE_HINT);
		}
		return Optional.empty();
	}

	public boolean yesNo(String question, String help, boolean defaultYes, Prompter prompter) {
		if (batch) {
			prompter.answered(question, defaultYes ? "yes" : "no", BATCH_REMARK);
			return defaultYes;
		}
		return prompter.yesNo(question, help, defaultYes);
	}

	private String inFile() {
		return file.map(path -> " in " + path).orElse("");
	}

}
