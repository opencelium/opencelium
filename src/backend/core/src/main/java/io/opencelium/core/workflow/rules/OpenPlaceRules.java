package io.opencelium.core.workflow.rules;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import io.opencelium.core.workflow.shared.WorkflowBody;

/// An open place is a script node, or a value of a node, with a stop script of an old template file.
public final class OpenPlaceRules {

	private OpenPlaceRules() {
	}

	/// The draft must have passed the examination of a save, which also limits its levels.
	public static CheckResult warningsOf(Map<String, ?> draft) {
		Findings findings = Findings.ofAStoredWorkflow();
		JsonPart part = JsonPart.of(new WorkflowBody(Map.of(WorkflowRules.DRAFT, draft))).at(WorkflowRules.DRAFT);
		examine(DraftScripts.of(part), findings);
		return findings.toResult(List.of());
	}

	static void examine(DraftScripts scripts, Findings findings) {
		scripts.nodes().forEach(node -> examine(node, node, findings));
		scripts.inFields().forEach(value -> examine(value, value.at(ScriptRules.SCRIPT), findings));
	}

	static boolean isStopScript(JsonPart value) {
		return causeOf(value.at(ScriptRules.SCRIPT)).isPresent();
	}

	private static void examine(JsonPart place, JsonPart script, Findings findings) {
		causeOf(script).ifPresent(cause -> findings.addOpenPlace(place, cause));
	}

	private static Optional<OpenPlaceCause> causeOf(JsonPart script) {
		return OpenPlaceCause.ofStopScript(script.at(ScriptRules.CODE).value());
	}

}
