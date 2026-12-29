package io.opencelium.execution.node;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.execution.path.Pauses;

final class ScriptInputs {

	/**
	 * A placeholder in an input stays its text, also in an {@code operation} node: a script may get an item only
	 * through an expression, which knows only the public items.
	 */
	private static final Placeholders NO_PLACEHOLDERS = new Placeholders(Set.of());

	private final NodeTexts texts;

	private final NodeErrors errors;

	private final Pauses pauses = new Pauses();

	private ScriptInputs(RunFill run, NodeErrors errors) {
		this.texts = NodeTexts.ofAFill(NO_PLACEHOLDERS, run, errors);
		this.errors = errors;
	}

	static Map<String, Object> filled(Map<String, Object> inputs, RunFill run, NodeErrors errors) {
		ScriptInputs fill = new ScriptInputs(run, errors);
		Map<String, Object> filled = new LinkedHashMap<>();
		inputs.forEach((name, input) -> filled.put(name,
				JsonCopy.of(input, part -> part instanceof OpenValue open && !errors.areComplete()
						? fill.givenFor(open) : part)));
		return filled;
	}

	/**
	 * The path of an error ends at the open value: the names inside it can be from an external system, and each reader
	 * of the run sees the path.
	 */
	private Object givenFor(OpenValue open) {
		Object json = RunValue.jsonOf(texts.givenInJson(open), UnaryOperator.identity());
		if (hasTooManyDigits(json)) {
			errors.tooManyDigits(open.place().asField());
		}
		return json;
	}

	/**
	 * A script gets a large number as a text with each digit, and with a large exponent this text can have gigabytes.
	 */
	private boolean hasTooManyDigits(Object json) {
		for (Object leaf : JsonLeaves.of(json)) {
			if (leaf instanceof Number number && ValueText.hasTooManyDigits(number)) {
				return true;
			}
			pauses.letOtherRunsWork();
		}
		return false;
	}

}
