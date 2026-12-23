package io.opencelium.core.workflow.edit;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A JSON Pointer (RFC 6901): the steps from a JSON value to 1 part of it. A step is the key of a value in an object, or
 * the index of an element in a list as text.
 *
 * @param steps the steps without an escape sequence; none for the full value
 */
record JsonPointer(List<String> steps) {

	private static final String SEPARATOR = "/";

	/** A {@code ~} that starts none of the 2 escape sequences. */
	private static final Pattern UNKNOWN_ESCAPE_SEQUENCE = Pattern.compile("~(?![01])");

	JsonPointer {
		steps = List.copyOf(steps);
	}

	/**
	 * Reads the text form of a pointer.
	 *
	 * @param text the text form, for example {@code /draft/nodes/createCI_1/url}
	 * @return the pointer; nothing when the text breaks the syntax of RFC 6901
	 */
	static Optional<JsonPointer> parse(String text) {
		if (text.isEmpty()) {
			return Optional.of(new JsonPointer(List.of()));
		}
		if (!text.startsWith(SEPARATOR) || UNKNOWN_ESCAPE_SEQUENCE.matcher(text).find()) {
			return Optional.empty();
		}
		// The negative limit keeps the empty steps at the end: "/foo/" names the empty key in the object "foo".
		String[] steps = text.substring(SEPARATOR.length()).split(SEPARATOR, -1);
		return Optional.of(new JsonPointer(Arrays.stream(steps).map(JsonPointer::withoutEscapeSequences).toList()));
	}

	/** The order of the 2 replacements gives {@code ~1} for {@code ~01}, and not {@code /}. */
	private static String withoutEscapeSequences(String step) {
		return step.replace("~1", SEPARATOR).replace("~0", "~");
	}

	/** @return {@code true} when this pointer names a part in the value of the other pointer, and not that value itself */
	boolean isBelow(JsonPointer other) {
		int length = other.steps.size();
		return steps.size() > length && steps.subList(0, length).equals(other.steps);
	}

	/** @return the steps to the object or the list that holds the part; only for a pointer with 1 step or more */
	List<String> stepsToTheParent() {
		return steps.subList(0, steps.size() - 1);
	}

	/** @return the key or the index of the part in its object or its list; only for a pointer with 1 step or more */
	String lastStep() {
		return steps.getLast();
	}

	/** Only the number of steps: a step is a key of the body, and a log line can show the text of a record. */
	@Override
	public String toString() {
		return "JsonPointer[steps=" + steps.size() + "]";
	}

}
