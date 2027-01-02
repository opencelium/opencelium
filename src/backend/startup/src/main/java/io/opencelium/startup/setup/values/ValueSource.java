package io.opencelium.startup.setup.values;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.prompt.Prompter;

public final class ValueSource {

	private static final String BATCH_REMARK = "batch";

	private final SetupNames names;

	private final SetupValues values;

	private final Optional<Path> file;

	private final boolean batch;

	private final EnvironmentSnapshot environment;

	public ValueSource(SetupNames names, SetupValues values, Optional<Path> file, boolean batch,
			EnvironmentSnapshot environment) {
		this.names = Objects.requireNonNull(names, "names");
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

	public String text(SetupValue<?> value, Prompter prompter) {
		Optional<EnvironmentSnapshot.Value> fromEnvironment = value.property().flatMap(environment::value);
		if (fromEnvironment.isPresent()) {
			return fromEnvironment(value, fromEnvironment.get(), prompter);
		}
		return given(value, prompter).orElseGet(() -> typed(value, prompter));
	}

	private static String typed(SetupValue<?> value, Prompter prompter) {
		if (value.property().flatMap(SetupProperty::secretVariable).isPresent()) {
			return prompter.secret(value.question());
		}
		if (value.property().filter(property -> property.form() == SetupProperty.Form.FLAG).isPresent()) {
			boolean defaultYes = Boolean.TRUE.equals(value.read().apply(value.defaultValue()));
			return String.valueOf(prompter.yesNo(value.question(), value.help(), defaultYes));
		}
		return prompter.text(value.question(), value.help(), value.defaultValue(), value.check());
	}

	private String fromEnvironment(SetupValue<?> value, EnvironmentSnapshot.Value variable, Prompter prompter) {
		String name = variable.variable();
		Optional<String> problem = value.check().apply(variable.text());
		if (problem.isPresent()) {
			throw badVariable(List.of(name), problem.get());
		}
		Optional<String> fromFile = values.get(value.key());
		if (fromFile.isPresent()) {
			Optional<String> fileProblem = value.check().apply(fromFile.get());
			if (fileProblem.isPresent()) {
				throw badFileValue(value.key(), fileProblem.get());
			}
			if (!value.read().apply(fromFile.get()).equals(value.read().apply(variable.text()))) {
				throw different(value.key(), List.of(name));
			}
		}
		prompter.answered(value.question(), value.shown().apply(variable.text()), "from the environment: " + name);
		return variable.text();
	}

	public Optional<String> fromFile(String key) {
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
	public SetupFailedException badFileValue(String key, String problem) {
		return SetupFailedException.failure("Bad value: " + key + inFile() + ": " + problem);
	}

	/** The message has no value: either one can hold a secret. */
	public SetupFailedException different(String key, List<String> variables) {
		return SetupFailedException.failure("Different values: " + key + inFile() + " and the variable"
				+ (variables.size() == 1 ? " " : "s ") + String.join(", ", variables) + ".",
				"Remove one of them, or give both the same value.");
	}

	public Optional<String> given(SetupValue<?> value, Prompter prompter) {
		Optional<String> given = values.get(value.key());
		if (given.isPresent()) {
			Optional<String> problem = value.check().apply(given.get());
			if (problem.isPresent()) {
				throw badFileValue(value.key(), problem.get());
			}
			prompter.answered(value.question(), value.shown().apply(given.get()), "from " + file.map(Path::toString)
					.orElse("the setup file"));
			return given;
		}
		if (batch) {
			throw SetupFailedException.failure("Missing value: " + value.key() + inFile(), names.templateHint());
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
