package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;

import io.opencelium.core.workflow.OpenPlace;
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
		search(scripts, findings::addOpenPlace);
	}

	static List<OpenPlace> openPlacesOf(DraftScripts scripts) {
		List<OpenPlace> openPlaces = new ArrayList<>();
		search(scripts, (place, cause) -> {
			if (openPlaces.size() < Findings.MAX_FINDINGS) {
				openPlaces.add(openPlaceAt(place, cause));
			}
		});
		return openPlaces;
	}

	static boolean isStopScript(JsonPart value) {
		return causeOf(value.at(ScriptRules.SCRIPT)).isPresent();
	}

	private static OpenPlace openPlaceAt(JsonPart place, OpenPlaceCause cause) {
		JsonPart node = Findings.nodeOf(place);
		List<String> steps = place.steps();
		String path = Findings.pointer(GlobalVariableRules.hasKeysTooLongForARun(steps) ? node.steps() : steps);
		return new OpenPlace((String) node.step(), path, cause.code(), cause.message(), cause.repair());
	}

	private static void search(DraftScripts scripts, BiConsumer<JsonPart, OpenPlaceCause> found) {
		scripts.nodes().forEach(node -> search(node, node, found));
		scripts.inFields().forEach(value -> search(value, value.at(ScriptRules.SCRIPT), found));
	}

	private static void search(JsonPart place, JsonPart script, BiConsumer<JsonPart, OpenPlaceCause> found) {
		causeOf(script).ifPresent(cause -> found.accept(place, cause));
	}

	private static Optional<OpenPlaceCause> causeOf(JsonPart script) {
		return OpenPlaceCause.ofStopScript(script.at(ScriptRules.CODE).value());
	}

}
