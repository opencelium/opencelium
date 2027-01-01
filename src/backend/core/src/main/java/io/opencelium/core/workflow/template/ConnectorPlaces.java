package io.opencelium.core.workflow.template;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.core.workflow.ConnectorUse;
import io.opencelium.core.workflow.rules.TemplateBodyRules;
import io.opencelium.core.workflow.rules.WorkflowRules;

/// The name of the place of each connector of a draft, in the order of the first node of each connector.
record ConnectorPlaces(Map<String, String> namesByConnectorKey) {

	ConnectorPlaces {
		namesByConnectorKey = Collections.unmodifiableMap(new LinkedHashMap<>(namesByConnectorKey));
	}

	/// The draft must be correct. A connector without a given name gets the lowest free number.
	static ConnectorPlaces of(Map<String, ?> draft, Map<String, String> givenNames) {
		Map<String, Object> nodes = objectOf(draft.get(WorkflowRules.NODES));
		Map<String, String> keysByAlias = WorkflowRules.connectorUsesOf(nodes)
			.stream()
			.collect(Collectors.toMap(ConnectorUse::alias, ConnectorUse::connector));
		Set<String> givenValues = new HashSet<>(givenNames.values());
		Map<String, String> names = new LinkedHashMap<>();
		int number = 1;
		List<OrderEntry> order = WorkflowRules.orderOf(nodes, (List<?>) draft.get(WorkflowRules.ORDER));
		for (String alias : aliasesOf(order).toList()) {
			String key = keysByAlias.get(alias);
			if (key == null || names.containsKey(key)) {
				continue;
			}
			String name = givenNames.get(key);
			if (name == null) {
				while (givenValues.contains(TemplateBodyRules.PLACE_NAME_WITHOUT_A_CHOICE + number)) {
					number++;
				}
				name = TemplateBodyRules.PLACE_NAME_WITHOUT_A_CHOICE + number++;
			}
			names.put(key, name);
		}
		return new ConnectorPlaces(names);
	}

	/// A copy of the draft, in which each node names the place of its connector. The draft stays as it is.
	Map<String, Object> replaceKeysIn(Map<String, ?> draft) {
		return replaceConnectorsIn(draft, namesByConnectorKey);
	}

	/// A copy of the draft, in which the connector of each node is its value in the map. The draft stays as it is.
	static Map<String, Object> replaceConnectorsIn(Map<String, ?> draft, Map<?, ?> replacements) {
		Map<String, Object> nodes = new LinkedHashMap<>(objectOf(draft.get(WorkflowRules.NODES)));
		for (ConnectorUse use : WorkflowRules.connectorUsesOf(nodes)) {
			Map<String, Object> node = new LinkedHashMap<>(objectOf(nodes.get(use.alias())));
			node.put(WorkflowRules.CONNECTOR, replacements.get(use.connector()));
			nodes.put(use.alias(), node);
		}
		Map<String, Object> replaced = new LinkedHashMap<>(draft);
		replaced.put(WorkflowRules.NODES, nodes);
		return replaced;
	}

	/// Without the connector keys and the names: a log line can show the text of a record.
	@Override
	public String toString() {
		return "ConnectorPlaces[places=" + namesByConnectorKey.size() + "]";
	}

	private static Stream<String> aliasesOf(List<OrderEntry> entries) {
		return entries.stream().flatMap(entry -> switch (entry) {
			case OrderEntry.Step step -> Stream.of(step.alias());
			case OrderEntry.Script _ -> Stream.<String>empty();
			case OrderEntry.If condition -> Stream.concat(aliasesOf(condition.then()), aliasesOf(condition.otherwise()));
			case OrderEntry.Loop loop -> aliasesOf(loop.body());
			case OrderEntry.Parallel parallel -> parallel.branches().stream().flatMap(ConnectorPlaces::aliasesOf);
		});
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> objectOf(Object value) {
		return (Map<String, Object>) value;
	}

}
