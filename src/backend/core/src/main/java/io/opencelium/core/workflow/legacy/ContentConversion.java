package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.core.invoker.names.OldOperationNames;
import io.opencelium.core.workflow.rules.ConversionWarnings;
import io.opencelium.core.workflow.rules.TemplateBodyRules;
import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.CheckResponse;

/// Makes the content of a template file from the old steps. 1 object is for 1 old template file.
final class ContentConversion {

	private static final String ALIAS = "alias";

	private static final String THEN = "then";

	private static final String ELSE = "else";

	private static final String BODY = "body";

	private static final String TYPE = "type";

	private static final String NAME = "name";

	private static final String METHOD = "method";

	private static final String URL = "url";

	private static final String OPERATION = "operation";

	private static final String CONDITION = "condition";

	private static final String ITEMS = "items";

	private static final String DATA_AGGREGATOR = "dataAggregator";

	private final Map<String, Object> places = new LinkedHashMap<>();

	private final Map<String, String> placesByConnectorId = new HashMap<>();

	private final Map<String, String> placesByInvoker = new HashMap<>();

	private final Map<String, Object> nodes = new LinkedHashMap<>();

	private final Aliases aliases = new Aliases();

	private final ConversionWarnings warnings = new ConversionWarnings();

	List<Object> orderOf(List<OldStep> steps) {
		List<Object> order = new ArrayList<>();
		steps.forEach(step -> add(step, order));
		return order;
	}

	Map<String, Object> places() {
		return places;
	}

	Map<String, Object> nodes() {
		return nodes;
	}

	List<CheckResponse.Entry> warnings() {
		return warnings.entries();
	}

	private void add(OldStep step, List<Object> order) {
		String alias = switch (step.kind()) {
			case OPERATION -> method(step, NodeType.OPERATION, order);
			case REQUEST -> method(step, NodeType.REQUEST, order);
			case WEBHOOK -> stopScript("a webhook step", order);
			case UNKNOWN_METHOD -> stopScript("a method with an unknown type", order);
			case UNKNOWN_OPERATOR -> stopScript("an operator with an unknown type", order);
			case IF -> condition(step, order);
			case LOOP -> loop(step, order);
		};
		Object aggregator = step.fields().get(DATA_AGGREGATOR);
		if (aggregator != null && !(aggregator instanceof Number number && number.doubleValue() == 0)) {
			warnings.partRemoved(alias, DATA_AGGREGATOR);
		}
		if (step.fields().get("jump") != null) {
			stopScript("a jump", order);
		}
		for (int i = numberOfGlobalWrites(step.fields().get("globalWrites")); i > 0; i--) {
			stopScript("a write of a global variable", order);
		}
	}

	private String method(OldStep step, NodeType type, List<Object> order) {
		stopScript("the values of the request", order);
		String oldName = step.fields().get("name") instanceof String name ? name : "";
		String id = OldOperationNames.idOf(oldName);
		String alias = aliases.claim(id);
		Map<String, Object> node = nodeOf(type);
		String label = step.fields().get("label") instanceof String text && !text.isEmpty() ? text : oldName;
		node.put(NAME, TextCut.cut(label, WorkflowRules.NODE_NAME_MAX_LENGTH));
		if (step.fields().get("request") instanceof Map<?, ?> request) {
			putText(node, METHOD, request.get("method"));
			putText(node, URL, request.get("endpoint"));
		}
		if (type == NodeType.OPERATION) {
			node.put(WorkflowRules.CONNECTOR, placeOf(step));
			node.put(OPERATION, id);
		}
		nodes.put(alias, node);
		order.add(entryOf(alias));
		return alias;
	}

	private String condition(OldStep step, List<Object> order) {
		String alias = block(step, NodeType.IF, CONDITION, "a condition");
		Map<String, Object> entry = entryOf(alias);
		entry.put(THEN, orderOf(step.steps()));
		entry.put(ELSE, List.of());
		order.add(entry);
		return alias;
	}

	private String loop(OldStep step, List<Object> order) {
		String alias = block(step, NodeType.LOOP, ITEMS, "the items of a loop");
		Map<String, Object> entry = entryOf(alias);
		entry.put(BODY, orderOf(step.steps()));
		order.add(entry);
		return alias;
	}

	private String block(OldStep step, NodeType type, String field, String cause) {
		String alias = aliases.claim(type.text());
		Map<String, Object> node = nodeOf(type);
		node.put(field, StopScript.field(cause, step.fields().get("expression")));
		nodes.put(alias, node);
		warnings.stopScript(alias, field);
		return alias;
	}

	/// This script holds no text of the file, which can be a credential.
	private String stopScript(String cause, List<Object> order) {
		String alias = aliases.claim(NodeType.SCRIPT.text());
		Map<String, Object> node = nodeOf(NodeType.SCRIPT);
		node.put(StopScript.CODE, StopScript.code(cause, null));
		nodes.put(alias, node);
		warnings.stopScript(alias);
		order.add(entryOf(alias));
		return alias;
	}

	/// A list or an object is no ID: many steps can share it, and its text would be made again for each one.
	private String placeOf(OldStep step) {
		// Not null: a null key is slow among many names with the hash code 0, because it has no order.
		String invoker = step.invoker() instanceof String name ? name : "";
		Object id = step.connectorId();
		if (id instanceof Number || id instanceof String) {
			return placesByConnectorId.computeIfAbsent(String.valueOf(id), _ -> newPlace(invoker));
		}
		return placesByInvoker.computeIfAbsent(invoker, _ -> newPlace(invoker));
	}

	private String newPlace(String invoker) {
		String place = TemplateBodyRules.PLACE_NAME_WITHOUT_A_CHOICE + (places.size() + 1);
		String name = TemplateFileRules.isInvokerName(invoker) ? invoker : null;
		places.put(place, Collections.singletonMap(TemplateFileRules.INVOKER, name));
		return place;
	}

	private static Map<String, Object> nodeOf(NodeType type) {
		Map<String, Object> node = new LinkedHashMap<>();
		node.put(TYPE, type.text());
		return node;
	}

	private static Map<String, Object> entryOf(String alias) {
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put(ALIAS, alias);
		return entry;
	}

	/// Only a text: an old object in the field could be a script with code of the file.
	private static void putText(Map<String, Object> node, String field, @Nullable Object value) {
		if (value instanceof String text) {
			node.put(field, text);
		}
	}

	private static int numberOfGlobalWrites(@Nullable Object writes) {
		if (writes instanceof Map<?, ?> entries) {
			return entries.size();
		}
		return writes == null ? 0 : 1;
	}

}
