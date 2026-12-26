package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.stream.Stream;

import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptForm;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;
import static io.opencelium.core.workflow.rules.FieldTable.Field.optional;

/**
 * The rules of a script: JavaScript code with its inputs. A script node holds the 2 in its fields {@value #CODE} and
 * {@value #INPUTS}. A script can also give the value of a field: an object with only the key {@value #SCRIPT}, whose
 * value has the same 2 fields. {@link DraftScripts} finds the scripts of a draft. The code reads each input as a variable,
 * so the name of an input is the name of a variable.
 * <p>
 * A run replaces no reference and no placeholder in the code. Code with the start of a reference is correct, but it gets a
 * warning: the OpenCelium user can expect a value there. An input with a placeholder outside an expression gets one for the
 * same reason.
 */
final class ScriptRules {

	/** The key of a script that gives the value of a field. */
	static final String SCRIPT = ScriptForm.KEY;

	/** The field of a script with its code, the body of 1 JavaScript function. */
	static final String CODE = "code";

	/** The field of a script with the value of each input by its name. */
	static final String INPUTS = "inputs";

	/** The largest number of inputs of 1 script. */
	static final int MAX_INPUTS = 50;

	/** The object that gives the value of a field. Each other key in it is an unknown field, also an expression. */
	private static final FieldTable SCRIPT_IN_A_FIELD = FieldTable
		.of(necessary(SCRIPT, ValueRules.object(withFields(FieldTable.of())::examine)));

	private ScriptRules() {
	}

	/** @return a table with the fields of the given table and with the 2 fields of a script */
	static FieldTable withFields(FieldTable table) {
		return table.with(necessary(CODE, ScriptRules::code), optional(INPUTS, ValueRules.object(ScriptRules::inputs)));
	}

	/** Examines each script that gives the value of a field. The rules of a node examine the script of a script node. */
	static void examine(DraftScripts scripts, Findings errors) {
		scripts.inFields().forEach(script -> SCRIPT_IN_A_FIELD.examine(script, errors));
	}

	/**
	 * The rule of the field {@value #CODE}: a text with more than white space, up to a largest number of characters.
	 * {@link ScriptCodeRules} examines the JavaScript in it.
	 */
	private static void code(JsonPart code, Findings errors) {
		ValueRules.text(code, errors).ifPresent(text -> {
			if (text.isBlank()) {
				errors.add(code, CheckCode.INVALID_VALUE);
			}
			else if (ValueRules.length(text) > ScriptCodeRules.MAX_CHARACTERS) {
				errors.add(code, CheckCode.SCRIPT_OUTSIDE_LIMITS);
			}
		});
	}

	/**
	 * The rules of the field {@value #INPUTS}. An incorrect name does not hide the errors of its value. An input holds
	 * no script, at each depth: only a reference gives an input the result of another script, the one of a script node.
	 *
	 * @param inputs the inputs of a script, a JSON object
	 */
	private static void inputs(JsonPart inputs, Findings errors) {
		if (inputs.children().count() > MAX_INPUTS) {
			errors.add(inputs, CheckCode.SCRIPT_OUTSIDE_LIMITS);
		}
		inputs.children().forEach(input -> {
			// The database keeps each correct input name as it is, so the name has no other rule.
			if (InputName.of((String) input.step()).isEmpty()) {
				errors.add(input, CheckCode.INVALID_INPUT_NAME);
			}
			DraftLimits.examineOutsideScripts(input, errors);
			scriptsIn(input).forEach(script -> errors.add(script, CheckCode.SCRIPT_NOT_PERMITTED));
		});
	}

	/**
	 * @param value any JSON value of a node, but not all inputs of a script: a key there is the name of an input
	 * @return {@code true} for an object with the key of a script, also when the script in it is incorrect
	 */
	static boolean isScript(JsonPart value) {
		return value.has(SCRIPT);
	}

	/**
	 * Finds the scripts in a value, but not a script in another script. The levels of the draft are in their limit, so the
	 * recursion has a limit too.
	 *
	 * @param value any JSON value of a node
	 * @return the value itself when it is a script; else each script in it, at each depth and in the order of the body
	 */
	static List<JsonPart> scriptsIn(JsonPart value) {
		List<JsonPart> found = new ArrayList<>();
		addScripts(value, found);
		return found;
	}

	private static void addScripts(JsonPart value, List<JsonPart> found) {
		if (isScript(value)) {
			found.add(value);
		}
		else {
			value.children().forEach(child -> addScripts(child, found));
		}
	}

	/**
	 * Gives the children for a rule that goes through a value at each depth. The rule does not go into a script: the inputs
	 * of a permitted script are a part of their own, and a script at another place has only the error of its place.
	 *
	 * @param value a value that is no script, or all inputs of a script
	 * @return the children of the value that are no script, in the order of the body
	 */
	static Stream<JsonPart> childrenOutsideScripts(JsonPart value) {
		return value.children().filter(child -> !isScript(child));
	}

	/**
	 * Names the code of each script that holds the start of a reference, also an escaped one, because the engine changes no
	 * character of the code.
	 */
	static void referencesInCode(DraftScripts scripts, Findings findings) {
		scripts.codes()
			.filter(code -> code.value() instanceof String text && text.contains(NodeRules.REFERENCE_START))
			.forEach(code -> findings.addWarning(code, CheckCode.REFERENCE_IN_CODE));
	}

	/**
	 * Names each text of an input that holds a placeholder. Only a connector operation gives a placeholder a value, so an
	 * OpenCelium user can expect one in the inputs of its scripts too. In each other node, a placeholder is a text at each
	 * place. An expression gives a placeholder its value, so its text gets no warning.
	 */
	static void placeholdersInInputs(DraftScripts scripts, Findings findings) {
		scripts.inputs()
			.filter(inputs -> NodeRules.typeOf(Findings.nodeOf(inputs)).filter(NodeType.OPERATION::equals).isPresent())
			.forEach(inputs -> placeholdersIn(inputs, findings));
	}

	private static void placeholdersIn(JsonPart value, Findings findings) {
		if (value.value() instanceof String text) {
			if (holdsAPlaceholder(text)) {
				findings.addWarning(value, CheckCode.PLACEHOLDER_IN_SCRIPT_INPUT);
			}
		}
		else {
			childrenOutsideScripts(value).filter(child -> !ExpressionRules.EXPRESSION.equals(child.step()))
				.forEach(child -> placeholdersIn(child, findings));
		}
	}

	/** Braces in the path of a reference, for example around a key in quotes, are a part of the reference. */
	private static boolean holdsAPlaceholder(String text) {
		BitSet placeholders = PlaceholderText.positionsIn(text);
		placeholders.andNot(WorkflowReference.positionsIn(text));
		return !placeholders.isEmpty();
	}

}
