package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.CheckResult;
import io.opencelium.core.workflow.rules.StopScriptPlace;
import io.opencelium.core.workflow.rules.TemplateDraftRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.script.ScriptEngine;

/// Puts a stop script at each part of the draft that a save refuses, so that the converter has no copy of a rule of a
/// save. 1 object is for 1 draft.
final class RefusedParts {

	/// The last examination is the one of the upload.
	private static final int MAX_EXAMINATIONS = 10;

	private static final String CAUSE = "a part that a save refuses";

	private final Map<String, Object> draft;

	private final ContentConversion content;

	private RefusedParts(Map<String, Object> draft, ContentConversion content) {
		this.draft = draft;
		this.content = content;
	}

	static void repair(Map<String, Object> draft, ContentConversion content, Optional<ScriptEngine> scriptEngine) {
		RefusedParts parts = new RefusedParts(draft, content);
		for (int examination = 1; examination < MAX_EXAMINATIONS; examination++) {
			// 2 errors of 1 script have 1 place, and a second repair of it would lose the old code.
			List<StopScriptPlace> places = examine(draft, scriptEngine).errors()
				.stream()
				.flatMap(error -> StopScriptPlace.of(draft, error.path(), StopScript::isStopScript).stream())
				.distinct()
				.toList();
			if (places.isEmpty()) {
				return;
			}
			parts.putStopScripts(places);
		}
	}

	/// Without a script engine, no code has an error: a stop script is a script too, so it could repair nothing.
	private static CheckResult examine(Map<String, Object> draft, Optional<ScriptEngine> scriptEngine) {
		return scriptEngine.isPresent() ? TemplateDraftRules.examine(draft, scriptEngine)
				: TemplateDraftRules.examineWithEachCodeCorrect(draft);
	}

	/// Changes the order 1 time for all places: an insert into a list for each place would take too long.
	private void putStopScripts(List<StopScriptPlace> places) {
		Map<String, String> scriptsBefore = new HashMap<>();
		Set<String> removedNodes = new HashSet<>();
		for (StopScriptPlace place : places) {
			Map<String, Object> node = content.nodes().get(place.alias());
			switch (place.kind()) {
				case VALUE -> replace(node, place);
				case BEFORE_NODE -> {
					stopBefore(place.alias(), scriptsBefore);
					remove(node, place.steps());
				}
				case NODE -> {
					stopBefore(place.alias(), scriptsBefore);
					removedNodes.add(place.alias());
				}
			}
		}
		removedNodes.forEach(alias -> {
			content.size().remove(alias);
			content.size().remove(content.nodes().remove(alias));
		});
		draft.put(WorkflowRules.ORDER,
				orderWith((List<?>) draft.get(WorkflowRules.ORDER), scriptsBefore, removedNodes));
	}

	private void stopBefore(String alias, Map<String, String> scriptsBefore) {
		content.addStopScriptBefore(alias, CAUSE).ifPresent(script -> scriptsBefore.put(alias, script));
	}

	private static List<Object> orderWith(List<?> order, Map<String, String> scriptsBefore, Set<String> removedNodes) {
		List<Object> changed = new ArrayList<>(order.size());
		for (Object item : order) {
			Map<?, ?> entry = (Map<?, ?>) item;
			Object alias = entry.get(ContentConversion.ALIAS);
			String script = scriptsBefore.get(alias);
			if (script != null) {
				changed.add(ContentConversion.entryOf(script));
			}
			if (!removedNodes.contains(alias)) {
				Map<Object, Object> copy = new LinkedHashMap<>();
				entry.forEach((field, value) -> copy.put(field,
						value instanceof List<?> inner ? orderWith(inner, scriptsBefore, removedNodes) : value));
				changed.add(copy);
			}
		}
		return changed;
	}

	/// The replaced value leaves the count of the size, so that a repaired part does not count 2 times.
	@SuppressWarnings("unchecked") // Each object and each list around a place is of the converter, and it can change.
	private void replace(Map<String, Object> node, StopScriptPlace place) {
		String last = place.steps().getLast();
		Object parent = parentOf(node, place.steps());
		if (parent instanceof Map<?, ?> object && object.containsKey(last)) {
			Object script = stopScriptFor(place.alias(), object.get(last));
			content.size().remove(((Map<String, Object>) object).put(last, script));
			content.size().add(script);
		}
		else if (parent instanceof List<?> list) {
			int i = Integer.parseInt(last);
			Object script = stopScriptFor(place.alias(), list.get(i));
			content.size().remove(((List<Object>) list).set(i, script));
			content.size().add(script);
		}
	}

	private Object stopScriptFor(String alias, @Nullable Object refused) {
		return StopScript.field(CAUSE, content.oldTextOf(alias, refused));
	}

	private void remove(Map<String, Object> node, List<String> steps) {
		String last = steps.getLast();
		if (parentOf(node, steps) instanceof Map<?, ?> object && object.containsKey(last)) {
			content.size().remove(last);
			content.size().remove(object.remove(last));
		}
	}

	/// `null` when another place of the same examination replaced or removed a value on the path.
	private static @Nullable Object parentOf(Map<String, Object> node, List<String> steps) {
		Object value = node;
		for (String step : steps.subList(0, steps.size() - 1)) {
			value = switch (value) {
				case Map<?, ?> object -> object.get(step);
				case List<?> list -> list.get(Integer.parseInt(step));
				case null, default -> null;
			};
		}
		return value;
	}

}
