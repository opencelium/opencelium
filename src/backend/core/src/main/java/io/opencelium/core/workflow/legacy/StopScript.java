package io.opencelium.core.workflow.legacy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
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

	/// The room of the lines in a code with each cause: the longest last line is counted first.
	private static final int ROOM_WITH_EACH_CAUSE = WorkflowRules.CODE_MAX_CHARACTERS
			- Arrays.stream(OpenPlaceCause.values()).mapToInt(cause -> cause.lastLine().length()).max().orElseThrow();

	private StopScript() {
	}

	static Map<String, Object> field(OpenPlaceCause cause, @Nullable Object oldText, Collection<String> lines) {
		return Map.of(ScriptForm.KEY, Map.of(CODE, code(cause, oldText, lines)));
	}

	/// A text around a reference can be a credential, so only a reference alone is a comment.
	static Map<String, Object> ofAReference(String text, ReferenceConversion references) {
		OpenPlaceCause cause = references.firstCause(OpenPlaceCause.OTHER, OldReference.readText(text));
		String oldText = OldReference.foundIn(text) == OldReference.Found.ALONE ? text : null;
		return references.nodeLines().stopScript(cause, oldText, text);
	}

	/// The old text is cut for the limit of a code, not `lines`: of too many of them, the last ones are absent.
	/// Give only an old expression or script as the old text: each other old text can be a credential.
	static String code(OpenPlaceCause cause, @Nullable Object oldText, Collection<String> lines) {
		String stop = cause.lastLine();
		int room = WorkflowRules.CODE_MAX_CHARACTERS - stop.length();
		String kept = String.join("", commentsThatFit(lines, room));
		int rest = room - kept.codePointCount(0, kept.length());
		return (oldText instanceof String text ? commentOf(text, rest) : "") + kept + stop;
	}

	/// The first lines that fit into a code with each cause. A file can give 1 field binding very many lines, and no
	/// stop script of it must read the others again.
	static List<String> linesThatFit(Collection<String> lines) {
		return lines.stream().limit(commentsThatFit(lines, ROOM_WITH_EACH_CAUSE).size()).toList();
	}

	private static List<String> commentsThatFit(Collection<String> lines, int room) {
		List<String> comments = new ArrayList<>();
		int rest = room;
		for (String line : lines) {
			// A line that is cut here has more characters than the room, so no part of a line stays.
			String comment = commentOf(line, WorkflowRules.CODE_MAX_CHARACTERS);
			rest -= comment.codePointCount(0, comment.length());
			if (rest < 0) {
				break;
			}
			comments.add(comment);
		}
		return comments;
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
