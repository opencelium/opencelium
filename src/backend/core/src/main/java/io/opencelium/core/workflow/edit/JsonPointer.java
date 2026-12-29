package io.opencelium.core.workflow.edit;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

record JsonPointer(List<String> steps) {

	private static final String SEPARATOR = "/";

	private static final Pattern UNKNOWN_ESCAPE_SEQUENCE = Pattern.compile("~(?![01])");

	JsonPointer {
		steps = List.copyOf(steps);
	}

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

	boolean isBelow(JsonPointer other) {
		int length = other.steps.size();
		return steps.size() > length && steps.subList(0, length).equals(other.steps);
	}

	List<String> stepsToTheParent() {
		return steps.subList(0, steps.size() - 1);
	}

	String lastStep() {
		return steps.getLast();
	}

	/** Only the number of steps: a step is a key of the body, and a log line can show the text of a record. */
	@Override
	public String toString() {
		return "JsonPointer[steps=" + steps.size() + "]";
	}

}
