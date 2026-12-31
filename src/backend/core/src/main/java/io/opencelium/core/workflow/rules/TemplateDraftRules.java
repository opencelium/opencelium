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
		List<String> names = new ArrayList<>();
		JsonPart part = JsonPart.of(new WorkflowBody(Map.of(WorkflowRules.DRAFT, draft))).at(WorkflowRules.DRAFT);
		WorkflowRules.draft(part, UnaryOperator.identity(), UnaryOperator.identity(), (pathsByName, addresses) -> {
			names.addAll(pathsByName.keySet());
			return GlobalVariableRules.eachUsable(pathsByName, addresses);
		}, scriptEngine, findings);
		CheckResult result = findings.toResult(names.stream().sorted().toList());
		return new CheckResult(result.errors(), List.of(), result.globalVariables());
	}

}
