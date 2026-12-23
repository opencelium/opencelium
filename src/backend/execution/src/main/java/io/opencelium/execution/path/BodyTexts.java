package io.opencelium.execution.path;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Makes the objects and the arrays of a JSON body that have the text form of a {@link LinkedHashMap} and of an
 * {@link ArrayList}, for example {@code {message=not found, codes=[1, null]}}. The function {@code concat()} of a path
 * joins these texts, so they are a part of its result.
 * <p>
 * The collections of the JVM copy the text of each level into the text of the level above it, so the time grows with the
 * size and also with the levels. Here, 1 pass writes each value 1 time. A path can name 1 object thousands of times, and
 * the function asks for its text each time without a check, so each text checks the limits of the evaluation first.
 * <p>
 * The text holds the values of the body, which can be a credential. No log line and no error may show it.
 */
final class BodyTexts {

	private final EvaluationGuard guard;

	/** @param guard the limits of the evaluation that reads the body */
	BodyTexts(EvaluationGuard guard) {
		this.guard = guard;
	}

	/** @return a new object without a name */
	Map<String, Object> newObject() {
		return new TextObject();
	}

	/** @return a new array without an element */
	List<Object> newArray() {
		return new TextArray();
	}

	private String textOf(Object value) {
		guard.checkNow();
		StringBuilder text = new StringBuilder();
		write(value, text);
		return text.toString();
	}

	/**
	 * The method calls itself for each level. The function {@code append()} can put a body into itself, and then only the
	 * check ends the text.
	 */
	private void write(Object value, StringBuilder text) {
		guard.check();
		switch (value) {
			case TextObject object -> {
				text.append('{');
				String separator = "";
				for (Map.Entry<String, Object> entry : object.entrySet()) {
					text.append(separator).append(entry.getKey()).append('=');
					write(entry.getValue(), text);
					separator = ", ";
				}
				text.append('}');
			}
			case TextArray array -> {
				text.append('[');
				String separator = "";
				for (Object element : array) {
					text.append(separator);
					write(element, text);
					separator = ", ";
				}
				text.append(']');
			}
			case null, default -> text.append(value);
		}
	}

	private final class TextObject extends LinkedHashMap<String, Object> {

		private static final long serialVersionUID = 1L;

		@Override
		public String toString() {
			return textOf(this);
		}

	}

	private final class TextArray extends ArrayList<Object> {

		private static final long serialVersionUID = 1L;

		@Override
		public String toString() {
			return textOf(this);
		}

	}

}
