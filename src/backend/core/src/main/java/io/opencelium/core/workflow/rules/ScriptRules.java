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

final class ScriptRules {

	static final String SCRIPT = ScriptForm.KEY;

	static final String CODE = "code";

	static final String INPUTS = "inputs";

	static final int MAX_INPUTS = 50;

	private static final FieldTable SCRIPT_IN_A_FIELD = FieldTable
		.of(necessary(SCRIPT, ValueRules.object(withFields(FieldTable.of())::examine)));

	private ScriptRules() {
	}

	static FieldTable withFields(FieldTable table) {
		return table.with(necessary(CODE, ScriptRules::code), optional(INPUTS, ValueRules.object(ScriptRules::inputs)));
	}

	static void examine(DraftScripts scripts, Findings errors) {
		scripts.inFields().forEach(script -> SCRIPT_IN_A_FIELD.examine(script, errors));
	}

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

	private static void inputs(JsonPart inputs, Findings errors) {
		if (inputs.children().count() > MAX_INPUTS) {
			errors.add(inputs, CheckCode.SCRIPT_OUTSIDE_LIMITS);
		}
		inputs.children().forEach(input -> {
			if (InputName.of((String) input.step()).isEmpty()) {
				errors.add(input, CheckCode.INVALID_INPUT_NAME);
			}
			DraftLimits.examineOutsideScripts(input, errors);
			scriptsIn(input).forEach(script -> errors.add(script, CheckCode.SCRIPT_NOT_PERMITTED));
		});
	}

	static boolean isScript(JsonPart value) {
		return value.has(SCRIPT);
	}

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

	static Stream<JsonPart> childrenOutsideScripts(JsonPart value) {
		return value.children().filter(child -> !isScript(child));
	}

	static void referencesInCode(DraftScripts scripts, Findings findings) {
		scripts.codes()
			.filter(code -> code.value() instanceof String text && text.contains(NodeRules.REFERENCE_START))
			.forEach(code -> findings.addWarning(code, CheckCode.REFERENCE_IN_CODE));
	}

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

	private static boolean holdsAPlaceholder(String text) {
		BitSet placeholders = PlaceholderText.positionsIn(text);
		placeholders.andNot(WorkflowReference.positionsIn(text));
		return !placeholders.isEmpty();
	}

}
