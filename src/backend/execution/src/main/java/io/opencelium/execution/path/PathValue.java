package io.opencelium.execution.path;

/**
 * What a path finds in a response: a JSON value, or the JSON text of that value for a run that keeps it. A value of a
 * response can be a credential, so no kind shows a value in its text form.
 */
public sealed interface PathValue {

	/**
	 * A value, which can also be the JSON value {@code null}. A path that names 1 place gives the value at that place, a
	 * path that can name more places gives a list, also with 0 values. For a list of names, for example
	 * <code>$.items[*]['id','name']</code>, each element of the list is 1 object with these names.
	 *
	 * @param value the JSON value: a {@link java.util.Map} for an object, a {@link java.util.List} for an array, a
	 *              {@link String}, a {@link Number} with each digit of the response, a {@link Boolean}, or {@code null}
	 *              for a JSON {@code null}
	 */
	record Found(Object value) implements PathValue {

		/** No value: a log line shows a record. */
		@Override
		public String toString() {
			return "Found[]";
		}

	}

	/**
	 * A value as its compact JSON text, for example {@code {"id":4711}}. A run keeps a value in this form, because the
	 * JSON value of a large text needs many times its memory. {@link EvaluationThreads#values} gives the value, and also a
	 * part of it.
	 *
	 * @param text the JSON text
	 */
	record JsonText(String text) implements PathValue {

		/** Only the length: a log line shows a record. */
		@Override
		public String toString() {
			return "JsonText[length=" + text.length() + "]";
		}

	}

	/** The response has nothing at the place that the path names, also when a text or a number is on the way to it. */
	record NoPlace() implements PathValue {

	}

	/**
	 * The path gives no result: a step of it is a function, for example {@code $.items.length()}, a filter of it has
	 * another function than {@code length()}, or the evaluation fails.
	 */
	record NoResult() implements PathValue {

	}

	/** A path other than {@code $} reads a body that is a text: it has no JSON media type or no correct JSON. */
	record NotReadable() implements PathValue {

	}

	/**
	 * The evaluation goes above a limit.
	 *
	 * @param limit the limit
	 */
	record AboveLimit(ExceededLimit limit) implements PathValue {

	}

}
