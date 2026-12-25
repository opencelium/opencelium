package io.opencelium.core.workflow.rules;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Optional;
import java.util.function.Predicate;

import io.opencelium.core.tenant.json.StoredJson;

/**
 * The limits of a draft, which come from the form that the database keeps: the levels, each number and each text that
 * the database keeps as it is, and the character U+0000 in a key. {@link StoredJson} has the rules of a number and of a
 * text, next to the write that they protect.
 */
final class DraftLimits {

	/** The largest number of levels: the draft is the first level, and each object and each list in it is 1 more. */
	static final int MAX_LEVELS = 100;

	private static final char NUL = '\0';

	private DraftLimits() {
	}

	/**
	 * Finds a part below the last level. The other rules go through a draft with recursion, so this rule runs before
	 * them. It uses no recursion itself, and it keeps 1 open object or list for each level.
	 *
	 * @param draft the draft, a JSON object
	 * @return the first object or list, in the order of the body, that is below the level {@value #MAX_LEVELS}
	 */
	static Optional<JsonPart> firstPartBelowTheLastLevel(JsonPart draft) {
		Deque<Iterator<JsonPart>> open = new ArrayDeque<>();
		open.push(draft.children().iterator());
		while (!open.isEmpty()) {
			if (!open.peek().hasNext()) {
				open.pop();
				continue;
			}
			JsonPart part = open.peek().next();
			if (part.isObject() || part.isList()) {
				if (open.size() == MAX_LEVELS) {
					return Optional.of(part);
				}
				open.push(part.children().iterator());
			}
		}
		return Optional.empty();
	}

	/**
	 * Names each number, each text and each key that the database does not keep as it is, in the value and at each depth
	 * in it. The levels of the draft are in their limit, so the recursion has a limit too.
	 *
	 * @param value any JSON value of a draft
	 */
	static void examine(JsonPart value, Findings errors) {
		examine(value, _ -> false, errors);
	}

	/**
	 * Examines a value of a node as {@link #examine(JsonPart, Findings)} does, but not what is in a script: the rules of a
	 * script examine its code and its inputs, and a second examination would give each error 2 times.
	 *
	 * @param value any JSON value of a node
	 */
	static void examineOutsideScripts(JsonPart value, Findings errors) {
		examine(value, ScriptRules::isScript, errors);
	}

	/** @param leftOut {@code true} for a value that this method does not examine; the key of such a value is examined */
	private static void examine(JsonPart value, Predicate<JsonPart> leftOut, Findings errors) {
		if (leftOut.test(value)) {
			return;
		}
		switch (value.value()) {
			case Number number when !StoredJson.keepsNumber(number) -> errors.add(value, CheckCode.OUTSIDE_LIMITS);
			case String text when !StoredJson.keepsText(text) -> errors.add(value, CheckCode.INVALID_VALUE);
			case null, default -> value.children().forEach(child -> {
				if (child.step() instanceof String key) {
					examineKey(key, child, errors);
				}
				examine(child, leftOut, errors);
			});
		}
	}

	/** The database keeps the character U+0000 in a text, but not in a key. */
	private static void examineKey(String key, JsonPart child, Findings errors) {
		if (key.indexOf(NUL) >= 0) {
			errors.add(child, CheckCode.CONTROL_CHARACTER);
		}
		else if (!StoredJson.keepsText(key)) {
			errors.add(child, CheckCode.INVALID_VALUE);
		}
	}

}
