package io.opencelium.core.workflow.legacy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.script.CodeLines;
import io.opencelium.execution.script.ScriptForm;

/// A script that always stops with an error, for a part that the converter cannot convert. A wrong value in its place
/// could damage data in an external system.
final class StopScript {

	static final String CODE = "code";

	static final String MARKED_VALUE = "a value with the key of a script or of an expression";

	private static final String A_REFERENCE = "a reference";

	private static final String COMMENT_START = "// ";

	private static final String STOP_START = "throw new Error('Not converted: ";

	/// Only a stop script ends with this text: a converted script ends with its `return` line.
	private static final String STOP_END = ". Replace this script.');";

	private StopScript() {
	}

	static Map<String, Object> field(String cause, @Nullable Object oldText) {
		return Map.of(ScriptForm.KEY, Map.of(CODE, code(cause, oldText)));
	}

	/// A text around a reference can be a credential, so only a reference alone is a comment.
	static Map<String, Object> ofAReference(String text) {
		return field(A_REFERENCE, OldReference.foundIn(text) == OldReference.Found.ALONE ? text : null);
	}

	/// Give only an old expression or script as the old text: each other old text can be a credential.
	static String code(String cause, @Nullable Object oldText) {
		String stop = STOP_START + cause + STOP_END;
		int room = WorkflowRules.CODE_MAX_CHARACTERS - stop.length();
		return oldText instanceof String text ? commentOf(text, room) + stop : stop;
	}

	static boolean isStopScript(@Nullable Object value) {
		return value instanceof Map<?, ?> field && field.get(ScriptForm.KEY) instanceof Map<?, ?> script
				&& script.get(CODE) instanceof String code && code.endsWith(STOP_END);
	}

	/// Calls `found` with the names and the numbers down to each stop script of the value. The list is correct only
	/// during the call.
	static void forEachIn(Object value, Consumer<List<String>> found) {
		forEachIn(value, new ArrayList<>(), found);
	}

	private static void forEachIn(@Nullable Object value, List<String> path, Consumer<List<String>> found) {
		switch (value) {
			case Map<?, ?> script when isStopScript(script) -> found.accept(path);
			case Map<?, ?> object -> object.forEach((name, below) -> {
				path.add((String) name);
				forEachIn(below, path, found);
				path.removeLast();
			});
			case List<?> list -> {
				for (int i = 0; i < list.size(); i++) {
					path.add(String.valueOf(i));
					forEachIn(list.get(i), path, found);
					path.removeLast();
				}
			}
			case null, default -> {
			}
		}
	}

	/// Each line needs its own comment start, because each line end of JavaScript ends a comment.
	private static String commentOf(String text, int maxCharacters) {
		StringBuilder comment = new StringBuilder();
		int room = maxCharacters;
		// Cut first: a very long text must not give millions of lines.
		for (String line : CodeLines.of(TextCut.cut(text, maxCharacters))) {
			int roomForTheLine = room - COMMENT_START.length() - 1;
			if (roomForTheLine < 0) {
				break;
			}
			String kept = TextCut.cut(readable(line), roomForTheLine);
			comment.append(COMMENT_START).append(kept).append('\n');
			room = roomForTheLine - kept.codePointCount(0, kept.length());
		}
		return comment.toString();
	}

	/// A save refuses a script with half of a surrogate pair, and the script engine refuses one with U+0000.
	private static String readable(String line) {
		return new String(line.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8).replace('\0', '?');
	}

}
