package io.opencelium.startup.setup.steps;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.SequencedMap;

import io.opencelium.startup.setup.files.FilePlan;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.values.Answer;
import io.opencelium.startup.setup.values.SetupProperty;
import io.opencelium.startup.setup.values.SetupValue;
import io.opencelium.startup.setup.values.ValueSource;

public class SetupAnswers {

	private final ValueSource values;

	private final FilePlan filePlan = new FilePlan();

	private final SequencedMap<String, Answer> answers = new LinkedHashMap<>();

	private final SequencedMap<String, String> environment = new LinkedHashMap<>();

	public SetupAnswers(ValueSource values) {
		this.values = Objects.requireNonNull(values, "values");
	}

	public final ValueSource values() {
		return values;
	}

	public final FilePlan filePlan() {
		return filePlan;
	}

	/// Only a value with a property goes into the files and has a row in the summary. For another value, the step says
	/// in its own answer or in its action what the value does.
	public final <T> T ask(SetupValue<T> value, Prompter prompter) {
		String text = values.text(value, prompter);
		T answer = value.read().apply(text);
		String read = answer.toString();
		value.property().ifPresent(property -> add(value.question(), value.shown().apply(read), property, read));
		return answer;
	}

	protected final void add(String label, String shown, SetupProperty property, String text) {
		add(values.environment().variableOf(property.name())
				.map(variable -> Answer.fromEnvironment(label, shown, property, List.of(variable)))
				.orElseGet(() -> Answer.given(label, shown, property, text)));
	}

	protected final void add(Answer answer) {
		answers.put(answer.label(), answer);
	}

	public final List<Answer> answers() {
		return List.copyOf(answers.values());
	}

	/// The entries of the env file, for the start in this process. Empty until the user confirms the summary.
	public final SequencedMap<String, String> environment() {
		return Collections.unmodifiableSequencedMap(environment);
	}

	final void putEnvironment(String name, String value) {
		environment.put(name, value);
	}

}
