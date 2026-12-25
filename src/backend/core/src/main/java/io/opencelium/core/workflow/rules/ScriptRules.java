package io.opencelium.core.workflow.rules;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.script.InputName;

/**
 * The rules of a script: JavaScript code with its inputs. A script node holds the 2 in its fields {@value #CODE} and
 * {@value #INPUTS}. The code reads each input as a variable, so the name of an input is the name of a variable.
 * <p>
 * A run replaces no reference and no placeholder in the code. So {@link NodeRules#partsWithReferences} gives only the
 * inputs to the rules of the references, of the expressions and of the global variables, and never the code. Code with the
 * start of a reference is correct, but it gets a warning: the OpenCelium user can expect a value there.
 */
final class ScriptRules {

	/** The field of a script with its code, the body of 1 JavaScript function. */
	static final String CODE = "code";

	/** The field of a script with the value of each input by its name. */
	static final String INPUTS = "inputs";

	/** The largest number of inputs of 1 script. */
	static final int MAX_INPUTS = 50;

	private ScriptRules() {
	}

	/** The rule of the field {@value #CODE}: a text with more than white space. */
	static void code(JsonPart code, Findings errors) {
		ValueRules.text(code, errors)
			.filter(String::isBlank)
			.ifPresent(_ -> errors.add(code, CheckCode.INVALID_VALUE));
	}

	/**
	 * The rules of the field {@value #INPUTS}. An incorrect name does not hide the errors of its value.
	 *
	 * @param inputs the inputs of a script, a JSON object
	 */
	static void inputs(JsonPart inputs, Findings errors) {
		if (inputs.children().count() > MAX_INPUTS) {
			errors.add(inputs, CheckCode.SCRIPT_OUTSIDE_LIMITS);
		}
		inputs.children().forEach(input -> {
			// The database keeps each correct input name as it is, so the name has no other rule.
			if (InputName.of((String) input.step()).isEmpty()) {
				errors.add(input, CheckCode.INVALID_INPUT_NAME);
			}
			DraftLimits.examine(input, errors);
		});
	}

	/**
	 * Names the code of each script node that holds the start of a reference, also an escaped one, because the engine
	 * changes no character of the code.
	 *
	 * @param draft the draft, a JSON object whose nodes can break each of their rules
	 */
	static void referencesInCode(JsonPart draft, Findings findings) {
		JsonPart nodes = draft.at(WorkflowRules.NODES);
		if (!nodes.isObject()) {
			return;
		}
		nodes.children()
			.filter(node -> NodeRules.typeOf(node).filter(NodeType.SCRIPT::equals).isPresent())
			.map(node -> node.at(CODE))
			.filter(code -> code.value() instanceof String text && text.contains(NodeRules.REFERENCE_START))
			.forEach(code -> findings.addWarning(code, CheckCode.REFERENCE_IN_CODE));
	}

}
