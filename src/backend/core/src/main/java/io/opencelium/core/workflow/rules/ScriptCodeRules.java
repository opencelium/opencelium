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

/**
 * The rules of the code of the scripts of a draft: the limits of all scripts together, and the check of each code with the
 * script engine of the installation. The check needs far more time than each other rule, so it comes after them, and an
 * examination does no check whose error has no space in the result.
 * <p>
 * Only a script in a new or changed node gets a check. An earlier script engine accepted a stored code, and a new one must
 * not stop each later save of the workflow. An installation without a script engine refuses such a script.
 */
final class ScriptCodeRules {

	/** The largest number of characters in the code of 1 script; a character is a Unicode code point. */
	static final int MAX_CHARACTERS = 50_000;

	/** The largest number of characters in the codes of all scripts of a draft. */
	static final int MAX_CHARACTERS_OF_A_DRAFT = 500_000;

	/** The largest number of scripts of a draft. */
	static final int MAX_SCRIPTS = 500;

	/** The largest number of characters of the cause of a syntax error. The cause can repeat a long word of the code. */
	private static final int MAX_CAUSE_CHARACTERS = 200;

	/** The longest wait of 1 examination for free threads. Requests that wait must not hold each thread of core. */
	private static final Duration MAX_WAIT = Duration.ofSeconds(5);

	private ScriptCodeRules() {
	}

	/**
	 * Names the syntax error of each code, and the first code whose check is above a limit: the check examines no more code
	 * after it, because each further one could need the full time too. A draft above a limit has only the error of that
	 * limit. It belongs to all scripts, so its place is the field with the nodes.
	 *
	 * @param scriptEngine the script engine of the installation; empty when the installation has none
	 * @throws ScriptsBusyException when no thread of the script engine was free in time
	 */
	static void examine(JsonPart draft, DraftScripts scripts, Optional<ScriptEngine> scriptEngine, Findings errors) {
		if (isAboveALimit(scripts)) {
			errors.add(draft.at(WorkflowRules.NODES), CheckCode.SCRIPT_OUTSIDE_LIMITS);
			return;
		}
		List<JsonPart> changed = scripts.withTheirFields().filter(script -> !errors.isInUnchangedNode(script)).toList();
		if (scriptEngine.isEmpty()) {
			changed.forEach(script -> errors.add(script.at(ScriptRules.CODE), CheckCode.SCRIPT_SERVICE_MISSING));
			return;
		}
		checkCodes(changed.stream().filter(ScriptCodeRules::hasACorrectForm).toList(), scriptEngine.get(), errors);
	}

	/** The nodes without a change count too, because the limits are those of the draft. */
	private static boolean isAboveALimit(DraftScripts scripts) {
		List<JsonPart> codes = scripts.codes().toList();
		return codes.size() > MAX_SCRIPTS || codes.stream()
			.mapToLong(code -> code.value() instanceof String text ? ValueRules.length(text) : 0)
			.sum() > MAX_CHARACTERS_OF_A_DRAFT;
	}

	/** Another rule names the error of each other script, and a script gets only 1 error for its code. */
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
					// The code has no error.
				}
				case ScriptCheck.Incorrect incorrect -> errors.addSyntaxError(code, messageOf(incorrect), incorrect.line());
				case ScriptCheck.AboveLimit _ -> {
					errors.add(code, CheckCode.SCRIPT_OUTSIDE_LIMITS);
					return;
				}
				case ScriptCheck.NoFreeThread _ -> throw new ScriptsBusyException();
			}
		}
	}

	/** An incorrect name has the error of another rule, and no variable of the code can have it. */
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
