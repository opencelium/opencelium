package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.CheckCode;
import io.opencelium.core.workflow.rules.CheckResult;
import io.opencelium.core.workflow.rules.Finding;
import io.opencelium.core.workflow.rules.OpenPlaceCause;
import io.opencelium.core.workflow.rules.StopScriptPlace;
import io.opencelium.core.workflow.rules.TemplateDraftRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.script.ScriptEngine;
import io.opencelium.execution.script.ScriptForm;

/// Puts a stop script at each part of the draft that a save refuses, so that the converter has no copy of a rule of a
/// save. 1 object is for 1 draft.
final class RefusedParts {

	/// The last examination is the one of the upload.
	private static final int MAX_EXAMINATIONS = 10;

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
			Map<StopScriptPlace, OpenPlaceCause> places = new LinkedHashMap<>();
			for (Finding error : examine(draft, scriptEngine).errors()) {
				StopScriptPlace.of(draft, error.path())
					.ifPresent(place -> places.merge(place, causeOf(error.code(), place), OpenPlaceCause::first));
			}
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

	private static OpenPlaceCause causeOf(CheckCode error, StopScriptPlace place) {
		return switch (error) {
			// A password in a URL is no typed credential of a header.
			case CLEAR_TEXT_CREDENTIAL -> place.steps().contains(RequestConversion.HEADER) ? OpenPlaceCause.CREDENTIAL
					: OpenPlaceCause.REFUSED;
			// Only a stop script of the converter stands at such a place, and its own cause counts.
			case SCRIPT_NOT_PERMITTED -> OpenPlaceCause.OTHER;
			default -> OpenPlaceCause.REFUSED;
		};
	}

	/// Changes the order 1 time for all places: an insert into a list for each place would take too long. A stop script
	/// before a node is written 1 time for all its places.
	private void putStopScripts(Map<StopScriptPlace, OpenPlaceCause> places) {
		Set<String> stoppedBefore = new LinkedHashSet<>();
		Set<String> removedNodes = new HashSet<>();
		places.forEach((place, cause) -> {
			Map<String, Object> node = content.nodes().get(place.alias());
			switch (place.kind()) {
				case VALUE -> replace(node, place, cause);
				case BEFORE_NODE -> {
					removeBeforeNode(node, place, cause);
					stoppedBefore.add(place.alias());
				}
				case NODE -> {
					content.standBefore(place.alias(), firstCauseIn(node, cause), null,
							content.nodeLines().oldPartsIn(node));
					stoppedBefore.add(place.alias());
					removedNodes.add(place.alias());
				}
			}
		});
		Map<String, String> scriptsBefore = new HashMap<>();
		stoppedBefore.forEach(alias -> content.addStopScriptBefore(alias)
			.ifPresent(script -> scriptsBefore.put(alias, script)));
		removedNodes.forEach(alias -> {
			content.size().remove(alias);
			content.size().remove(content.nodes().remove(alias));
		});
		draft.put(WorkflowRules.ORDER,
				orderWith((List<?>) draft.get(WorkflowRules.ORDER), scriptsBefore, removedNodes));
	}

	private static OpenPlaceCause firstCauseIn(@Nullable Object value, OpenPlaceCause known) {
		if (value instanceof Map<?, ?> object && object.get(ScriptForm.KEY) instanceof Map<?, ?> script) {
			return OpenPlaceCause.ofStopScript(script.get(StopScript.CODE))
				.map(cause -> OpenPlaceCause.first(known, cause))
				.orElse(known);
		}
		Collection<?> children = switch (value) {
			case Map<?, ?> object -> object.values();
			case List<?> list -> list;
			case null, default -> List.of();
		};
		OpenPlaceCause first = known;
		for (Object child : children) {
			first = firstCauseIn(child, first);
		}
		return first;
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
	private void replace(Map<String, Object> node, StopScriptPlace place, OpenPlaceCause cause) {
		String last = place.steps().getLast();
		Object parent = parentOf(node, place.steps());
		if (parent instanceof Map<?, ?> object && object.containsKey(last)) {
			Object script = stopScriptFor(place.alias(), object.get(last), cause);
			content.size().remove(((Map<String, Object>) object).put(last, script));
			content.size().add(script);
		}
		else if (parent instanceof List<?> list) {
			int i = Integer.parseInt(last);
			Object script = stopScriptFor(place.alias(), list.get(i), cause);
			content.size().remove(((List<Object>) list).set(i, script));
			content.size().add(script);
		}
	}

	private Object stopScriptFor(String alias, @Nullable Object refused, OpenPlaceCause cause) {
		OldFieldBinding binding = content.bindingOfTheCode(refused);
		// A converted code that a save refuses has its own cause, also for a name or a path in an input of it.
		if (binding != null) {
			return binding.stopScript(OpenPlaceCause.CODE, content.nodeLines(), binding);
		}
		String old = content.oldExpressionOf(alias);
		Object oldPart = old != null ? old : content.nodeLines().oldPartsIn(refused);
		return content.nodeLines().stopScript(firstCauseIn(refused, cause), old, oldPart);
	}

	/// Nothing goes when another place of the same examination removed or replaced a value on the path already.
	private void removeBeforeNode(Map<String, Object> node, StopScriptPlace place, OpenPlaceCause cause) {
		String last = place.steps().getLast();
		if (parentOf(node, place.steps()) instanceof Map<?, ?> object && object.containsKey(last)) {
			content.size().remove(last);
			Object removed = object.remove(last);
			content.size().remove(removed);
			// The name of a header can be an old text too.
			content.standBefore(place.alias(), firstCauseIn(removed, cause), place.steps(),
					List.of(last, content.nodeLines().oldPartsIn(removed)));
		}
		else {
			content.standBefore(place.alias(), cause, null, null);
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
