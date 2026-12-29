package io.opencelium.core.workflow.rules;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.workflow.shared.ScriptsBusyException;
import io.opencelium.execution.script.InputName;
import io.opencelium.execution.script.ScriptCheck;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.WaitBudget;

final class ScriptCodeRules {

	static final int MAX_CHARACTERS = 50_000;

	static final int MAX_CHARACTERS_OF_A_DRAFT = 500_000;

	static final int MAX_SCRIPTS = 500;

	/** The cause can repeat a long word of the code. */
	private static final int MAX_CAUSE_CHARACTERS = 200;

	/** For all scripts of 1 examination together. Requests that wait must not hold each thread of core. */
	private static final Duration MAX_WAIT = Duration.ofSeconds(5);

	private ScriptCodeRules() {
	}

	static void examine(JsonPart draft, DraftScripts scripts, Optional<ScriptEngine> scriptEngine, Findings errors) {
		if (isAboveALimit(scripts)) {
			errors.add(draft.at(WorkflowRules.NODES), CheckCode.SCRIPT_OUTSIDE_LIMITS);
			return;
		}
		// An earlier script engine accepted the code in a node without a change, and a new one must not stop each later
		// save.
		List<JsonPart> changed = scripts.withTheirFields().filter(script -> !errors.isInUnchangedNode(script)).toList();
		if (scriptEngine.isEmpty()) {
			changed.forEach(script -> errors.add(script.at(ScriptRules.CODE), CheckCode.SCRIPT_SERVICE_MISSING));
			return;
		}
		checkCodes(changed.stream().filter(ScriptCodeRules::hasACorrectForm).toList(), scriptEngine.get(), errors);
	}

	private static boolean isAboveALimit(DraftScripts scripts) {
		List<JsonPart> codes = scripts.codes().toList();
		return codes.size() > MAX_SCRIPTS || codes.stream()
			.mapToLong(code -> code.value() instanceof String text ? ValueRules.length(text) : 0)
			.sum() > MAX_CHARACTERS_OF_A_DRAFT;
	}

	private static boolean hasACorrectForm(JsonPart script) {
		return script.at(ScriptRules.CODE).value() instanceof String code && !code.isBlank() && StoredJson.keepsText(code)
				&& ValueRules.length(code) <= MAX_CHARACTERS
				&& script.at(ScriptRules.INPUTS).children().count() <= ScriptRules.MAX_INPUTS;
	}

	private static void checkCodes(List<JsonPart> scripts, ScriptEngine scriptEngine, Findings errors) {
		WaitBudget wait = new WaitBudget(MAX_WAIT);
		for (JsonPart script : scripts) {
			if (errors.isFull()) {
				return;
			}
			JsonPart code = script.at(ScriptRules.CODE);
			switch (scriptEngine.check((String) code.value(), inputNamesOf(script), wait)) {
				case ScriptCheck.Correct _ -> {
				}
				case ScriptCheck.Incorrect incorrect -> errors.addSyntaxError(code, messageOf(incorrect), incorrect.line());
				case ScriptCheck.AboveLimit _ -> {
					// No check of the next codes, because each of them could need the full time too.
					errors.add(code, CheckCode.SCRIPT_OUTSIDE_LIMITS);
					return;
				}
				case ScriptCheck.NoFreeThread _ -> throw new ScriptsBusyException();
			}
		}
	}

	private static List<InputName> inputNamesOf(JsonPart script) {
		JsonPart inputs = script.at(ScriptRules.INPUTS);
		return inputs.isObject()
				? inputs.children().map(input -> InputName.of((String) input.step())).flatMap(Optional::stream).toList()
				: List.of();
	}

	private static String messageOf(ScriptCheck.Incorrect incorrect) {
		String cause = incorrect.cause();
		if (cause == null) {
			return CheckCode.SCRIPT_SYNTAX.message();
		}
		return ValueRules.length(cause) <= MAX_CAUSE_CHARACTERS ? cause
				: cause.substring(0, cause.offsetByCodePoints(0, MAX_CAUSE_CHARACTERS));
	}

}
