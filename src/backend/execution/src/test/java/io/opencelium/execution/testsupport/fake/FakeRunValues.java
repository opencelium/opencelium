package io.opencelium.execution.testsupport.fake;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.opencelium.execution.ocel.MissingReason;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.ocel.ValueAnswer;
import io.opencelium.execution.ocel.ValueQuestion;
import io.opencelium.execution.ocel.ValueQuestion.ItemValue;
import io.opencelium.execution.ocel.ValueQuestion.ReferenceValue;
import io.opencelium.execution.testsupport.fixture.RunFixture;

/**
 * The values of 1 node without a run: a test gives the answer for each text of a reference or of a placeholder, and the
 * fake records each question. As in a run, a placeholder without an answer is a missing value, and a reference without an
 * answer is an error of the engine, because the start of the run did not name it.
 */
public final class FakeRunValues implements RunValues {

	private static final String REFERENCE_START = "{#";

	private final Map<ValueQuestion, ValueAnswer> answers = new HashMap<>();

	/** The text of each question that has an answer: a reference does not show its text. */
	private final Map<ValueQuestion, String> texts = new HashMap<>();

	private final List<String> questions = new ArrayList<>();

	/**
	 * @param text  the text of 1 correct reference or placeholder, for example <code>{#global.limit}</code>
	 * @param value the JSON value, which can be {@code null}
	 */
	public FakeRunValues withValue(String text, Object value) {
		return withAnswer(text, new ValueAnswer.Value(value, false));
	}

	/** The text names a secret global variable with this value, so the answer has the secret mark. */
	public FakeRunValues withSecret(String text, String value) {
		return withAnswer(text, new ValueAnswer.Value(value, true));
	}

	/** The run has no value for the text. */
	public FakeRunValues withMissing(String text, MissingReason reason) {
		return withAnswer(text, new ValueAnswer.Missing(reason));
	}

	/** The run gives this answer for the text. */
	public FakeRunValues withAnswer(String text, ValueAnswer answer) {
		ValueQuestion question = questionOf(text);
		answers.put(question, answer);
		texts.put(question, text);
		return this;
	}

	@Override
	public ValueAnswer answer(ValueQuestion question) {
		questions.add(textOf(question));
		ValueAnswer answer = answers.get(question);
		if (answer != null) {
			return answer;
		}
		return switch (question) {
			case ItemValue _ -> new ValueAnswer.Missing(MissingReason.NO_ITEM);
			case ReferenceValue _ ->
				throw new IllegalStateException("The start of the run did not name this reference for the node.");
		};
	}

	/** @return the text of each question in the order in which it came, also 1 question 2 times */
	public List<String> questions() {
		return List.copyOf(questions);
	}

	private static ValueQuestion questionOf(String text) {
		return text.startsWith(REFERENCE_START) ? new ReferenceValue(RunFixture.read(text))
				: new ItemValue(text.substring(1, text.length() - 1));
	}

	private String textOf(ValueQuestion question) {
		return switch (question) {
			case ItemValue(String item) -> "{" + item + "}";
			case ReferenceValue _ -> texts.getOrDefault(question, "a reference without an answer");
		};
	}

}
