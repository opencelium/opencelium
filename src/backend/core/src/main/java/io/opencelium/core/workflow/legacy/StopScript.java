package io.opencelium.core.workflow.legacy;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.OpenPlaceCause;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.script.CodeLines;
import io.opencelium.execution.script.ScriptForm;

/// A script that always stops with an error, for a part that the converter cannot convert. A wrong value in its place
/// could damage data in an external system.
final class StopScript {

	static final String CODE = "code";

	private static final String COMMENT_START = "// ";

	private StopScript() {
	}

	static Map<String, Object> field(OpenPlaceCause cause, @Nullable Object oldText) {
		return Map.of(ScriptForm.KEY, Map.of(CODE, code(cause, oldText)));
	}

	/// A text around a reference can be a credential, so only a reference alone is a comment.
	static Map<String, Object> ofAReference(String text, ReferenceConversion references) {
		OpenPlaceCause cause = references.firstCause(OpenPlaceCause.OTHER, OldReference.readText(text));
		return field(cause, OldReference.foundIn(text) == OldReference.Found.ALONE ? text : null);
	}

	/// Give only an old expression or script as the old text: each other old text can be a credential.
	static String code(OpenPlaceCause cause, @Nullable Object oldText) {
		String stop = cause.lastLine();
		int room = WorkflowRules.CODE_MAX_CHARACTERS - stop.length();
		return oldText instanceof String text ? commentOf(text, room) + stop : stop;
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
