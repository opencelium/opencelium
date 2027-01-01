package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.execution.script.ScriptEngine;

public final class TemplateDraftRules {

	private TemplateDraftRules() {
	}

	/// The errors of a save that need no connector and no global variable: they can be different at each use, so each
	/// one counts as usable. The result has no warning, and it names the global variables of the references.
	public static CheckResult examine(Map<String, ?> draft, Optional<ScriptEngine> scriptEngine) {
		Findings findings = new Findings(_ -> false, Set.of());
		JsonPart part = JsonPart.of(new WorkflowBody(Map.of(WorkflowRules.DRAFT, draft))).at(WorkflowRules.DRAFT);
		List<String> names = examine(part, scriptEngine, findings);
		return withoutWarnings(findings, names);
	}

	/// For the converter of an old template file, which puts stop scripts into the draft until no error is left. Each
	/// code counts as correct, so that only the examination of the upload waits for the script engine.
	public static CheckResult examineWithEachCodeCorrect(Map<String, ?> draft) {
		return examine(draft, WorkflowRules.EACH_CODE_CORRECT);
	}

	static List<String> examine(JsonPart draft, Optional<ScriptEngine> scriptEngine, Findings findings) {
		List<String> names = new ArrayList<>();
		WorkflowRules.draft(draft, UnaryOperator.identity(), UnaryOperator.identity(), (pathsByName, addresses) -> {
			names.addAll(pathsByName.keySet());
			return GlobalVariableRules.eachUsable(pathsByName, addresses);
		}, scriptEngine, findings);
		return names.stream().sorted().toList();
	}

	/// A workflow template has no warning of a save.
	static CheckResult withoutWarnings(Findings findings, List<String> globalVariables) {
		CheckResult result = findings.toResult(globalVariables);
		return new CheckResult(result.errors(), List.of(), result.globalVariables());
	}

}
