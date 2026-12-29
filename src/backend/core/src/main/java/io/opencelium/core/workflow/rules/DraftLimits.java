package io.opencelium.core.workflow.rules;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Iterator;
import java.util.Optional;
import java.util.function.Predicate;

import io.opencelium.core.tenant.json.StoredJson;

final class DraftLimits {

	/**
	 * MongoDB supports no more than 100 levels in a document. The nodes, the order and the layout are fields of the
	 * workflow document, so a level of the draft is a level of the document.
	 */
	static final int MAX_LEVELS = 100;

	private static final char NUL = '\0';

	private DraftLimits() {
	}

	/**
	 * Must come before the other rules, which use recursion, and must use none itself: a JSON Patch can put more levels
	 * into a workflow than the JSON parser permits.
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

	static void examine(JsonPart value, Findings errors) {
		examine(value, _ -> false, errors);
	}

	static void examineOutsideScripts(JsonPart value, Findings errors) {
		examine(value, ScriptRules::isScript, errors);
	}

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
