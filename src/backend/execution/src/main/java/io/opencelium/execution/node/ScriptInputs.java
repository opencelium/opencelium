package io.opencelium.execution.node;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.execution.path.Pauses;

/**
 * Fills the inputs of 1 script with the values of 1 execution, for a script node, for a script in a field and for a script
 * that is a condition.
 */
final class ScriptInputs {

	/** A placeholder of an item is only a text in an input, also in an {@code operation} node. */
	private static final Placeholders NO_PLACEHOLDERS = new Placeholders(Set.of());

	private final NodeTexts texts;

	private final NodeErrors errors;

	private final Pauses pauses = new Pauses();

	private ScriptInputs(RunFill run, NodeErrors errors) {
		this.texts = NodeTexts.ofAFill(NO_PLACEHOLDERS, run, errors);
		this.errors = errors;
	}

	/**
	 * @param inputs the value of each input by its name, with an {@link OpenValue} for each value of the run
	 * @param run    gives the values of this execution
	 * @param errors gets the error of each incorrect place in an input
	 * @return the JSON value of each input by its name, for the script; not complete when there is an error
	 */
	static Map<String, Object> filled(Map<String, Object> inputs, RunFill run, NodeErrors errors) {
		ScriptInputs fill = new ScriptInputs(run, errors);
		Map<String, Object> filled = new LinkedHashMap<>();
		inputs.forEach((name, input) -> filled.put(name,
				JsonCopy.of(input, part -> part instanceof OpenValue open && !errors.areComplete()
						? fill.givenFor(open) : part)));
		return filled;
	}

	/**
	 * Gives the value of the run for 1 place in an input. The path of an error ends at this place, because the names in the
	 * value are from an external system, and each reader of the run sees the path.
	 *
	 * @return the JSON value; the open value itself when the run has no value for it
	 */
	private Object givenFor(OpenValue open) {
		Object json = RunValue.jsonOf(texts.givenInJson(open), UnaryOperator.identity());
		if (hasTooManyDigits(json)) {
			errors.tooManyDigits(open.place().asField());
		}
		return json;
	}

	/** A number with a large exponent has a text of gigabytes, and a script gets a large number as a text. */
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
