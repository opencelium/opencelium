package io.opencelium.core.workflow.store;

import java.util.LinkedHashMap;
import java.util.Map;

import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.WorkflowBody;
import io.opencelium.core.workflow.shared.WorkflowSettings;

/**
 * The fields of the body of a workflow that core keeps. The other fields of a body come from a read form, and a save
 * ignores them.
 *
 * @param name        the workflow name
 * @param description the description; {@code null} when the body gives none
 * @param settings    the settings; without a choice when the body gives none
 * @param draft       the nodes, their order and the layout, each as a JSON value; the layout has no entry of an alias
 *                    that no node has
 */
record WorkflowFields(String name, String description, WorkflowSettings settings, Map<String, ?> draft) {

	/** @param body the body of a workflow without an error, so each field has its JSON type */
	static WorkflowFields of(WorkflowBody body) {
		Map<String, Object> fields = body.fields();
		return new WorkflowFields((String) fields.get(WorkflowRules.NAME),
				(String) fields.get(WorkflowRules.DESCRIPTION),
				fields.get(WorkflowRules.SETTINGS) instanceof Map<?, ?> settings ? WorkflowSettings.of(settings)
						: WorkflowSettings.NO_CHOICE,
				withoutUnknownAliasesInTheLayout((Map<?, ?>) fields.get(WorkflowRules.DRAFT)));
	}

	/** A draft without a layout gets none. */
	private static Map<String, ?> withoutUnknownAliasesInTheLayout(Map<?, ?> draft) {
		Map<?, ?> nodes = (Map<?, ?>) draft.get(WorkflowRules.NODES);
		Map<String, Object> kept = new LinkedHashMap<>();
		kept.put(WorkflowRules.NODES, nodes);
		kept.put(WorkflowRules.ORDER, draft.get(WorkflowRules.ORDER));
		if (draft.get(WorkflowRules.LAYOUT) instanceof Map<?, ?> layout) {
			Map<Object, Object> known = new LinkedHashMap<>(layout);
			known.keySet().retainAll(nodes.keySet());
			kept.put(WorkflowRules.LAYOUT, known);
		}
		return kept;
	}

	/** Without a value: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "WorkflowFields[draft=" + draft.keySet() + "]";
	}

}
