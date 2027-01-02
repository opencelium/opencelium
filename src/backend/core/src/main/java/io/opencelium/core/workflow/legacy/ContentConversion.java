package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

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

	static final String ALIAS = "alias";

	private static final String THEN = "then";

	private static final String ELSE = "else";

	private static final String BODY = "body";

	private static final String TYPE = "type";

	private static final String NAME = "name";

	private static final String OPERATION = "operation";

	private static final String CONDITION = "condition";

	private static final String ITEMS = "items";

	private static final String DATA_AGGREGATOR = "dataAggregator";

	private final Map<String, Object> places = new LinkedHashMap<>();

	private final Map<String, String> placesByConnectorId = new HashMap<>();

	private final Map<String, String> placesByInvoker = new HashMap<>();

	private final Map<String, Map<String, Object>> nodes = new LinkedHashMap<>();

	private final ConversionWarnings removedParts = new ConversionWarnings();

	private final Set<String> nodesAfterAStopScript = new HashSet<>();

	private final Map<String, String> oldExpressions = new HashMap<>();

	private final Aliases aliases = new Aliases();

	private final ResultSize size = new ResultSize();

	private final FieldBindings bindings;

	private final StepScopes scopes;

	ContentConversion(FieldBindings bindings, StepScopes scopes) {
		this.bindings = bindings;
		this.scopes = scopes;
	}

	ResultSize size() {
		return size;
	}

	List<Object> orderOf(List<OldStep> steps) {
		List<Object> order = new ArrayList<>();
		steps.forEach(step -> add(step, order));
		return order;
	}

	/// Without a place that has no node, which an upload refuses: a stop script can take the place of its only node.
	Map<String, Object> places() {
		Set<Object> named = nodes.values()
			.stream()
			.map(node -> node.get(WorkflowRules.CONNECTOR))
			.collect(Collectors.toSet());
		Map<String, Object> used = new LinkedHashMap<>(places);
		used.keySet().retainAll(named);
		return used;
	}

	Map<String, Map<String, Object>> nodes() {
		return nodes;
	}

	/// The old text of the converted expression of an IF or a LOOP node, or the old code of a converted script, for its
	/// stop script. Null for each other value.
	@Nullable String oldTextOf(String alias, @Nullable Object converted) {
		String expression = oldExpressions.get(alias);
		return expression != null ? expression : bindings.oldCodeOf(converted);
	}

	/// 1 warning for each stop script and each removed part of the nodes that stay. The stop scripts come first, so
	/// that many removed parts do not hide them.
	List<CheckResponse.Entry> warnings() {
		ConversionWarnings stopScripts = new ConversionWarnings();
		nodes.forEach((alias, node) -> {
			if (NodeType.SCRIPT.text().equals(node.get(TYPE))) {
				stopScripts.stopScript(alias, List.of());
			}
			else {
				StopScript.forEachIn(node, steps -> stopScripts.stopScript(alias, steps));
			}
		});
		// A repair can replace a node that had a removed part.
		return ConversionWarnings.before(stopScripts.entries(),
				removedParts.entries().stream().filter(warning -> nodes.containsKey(warning.alias())).toList());
	}

	/// Adds a script node, which the caller puts into the order. Its code holds no text of the file, which can be a
	/// credential.
	String addStopScript(String cause) {
		String alias = aliases.claim(NodeType.SCRIPT.text());
		Map<String, Object> node = nodeOf(NodeType.SCRIPT);
		node.put(StopScript.CODE, StopScript.code(cause, null));
		keep(alias, node);
		return alias;
	}

	/// Empty when the node has such a script node: 1 stop before a node is sufficient. The caller puts it into the
	/// order.
	Optional<String> addStopScriptBefore(String alias, String cause) {
		return nodesAfterAStopScript.add(alias) ? Optional.of(addStopScript(cause)) : Optional.empty();
	}

	static Map<String, Object> entryOf(String alias) {
		Map<String, Object> entry = new LinkedHashMap<>();
		entry.put(ALIAS, alias);
		return entry;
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
			removedParts.partRemoved(alias, List.of(DATA_AGGREGATOR));
		}
		if (step.fields().get("jump") != null) {
			stopScript("a jump", order);
		}
		for (int i = numberOfGlobalWrites(step.fields().get("globalWrites")); i > 0; i--) {
			stopScript("a write of a global variable", order);
		}
	}

	private String method(OldStep step, NodeType type, List<Object> order) {
		String id = OldOperationNames.idOf(step.name());
		String alias = aliases.claim(id);
		Map<String, Object> node = nodeOf(type);
		node.put(NAME, TextCut.cut(step.title(), WorkflowRules.NODE_NAME_MAX_LENGTH));
		if (type == NodeType.OPERATION) {
			node.put(WorkflowRules.CONNECTOR, placeOf(step));
			node.put(OPERATION, id);
		}
		keep(alias, node);
		Map<?, ?> old = step.fields().get("request") instanceof Map<?, ?> object ? object : Map.of();
		RequestConversion request = new RequestConversion(old, bindings.targetOf(step),
				part -> removedParts.partRemoved(alias, part), new ReferenceConversion(scopes, size));
		request.writeTo(node);
		// A stop script replaces a node without one of the 2 fields, so no reference can read it.
		if (node.containsKey(RequestConversion.METHOD) && node.containsKey(RequestConversion.URL)) {
			scopes.converted(step, alias);
		}
		if (request.removedAFilledName()) {
			addStopScriptBefore(alias, "a query name with a reference or a placeholder")
				.ifPresent(script -> order.add(entryOf(script)));
		}
		order.add(entryOf(alias));
		return alias;
	}

	private String condition(OldStep step, List<Object> order) {
		String alias = aliases.claim(NodeType.IF.text());
		// Before the IF is entered: its condition is read outside its branches.
		block(alias, NodeType.IF, CONDITION, conditionOf(step, alias));
		Map<String, Object> entry = entryOf(alias);
		entry.put(THEN, orderInside(step, alias, null));
		entry.put(ELSE, List.of());
		order.add(entry);
		return alias;
	}

	private Object conditionOf(OldStep step, String alias) {
		String old = step.expression();
		String expression = old == null ? null
				: ConditionWriter.expressionOf(old, new ReferenceConversion(scopes, size));
		return convertedOrStopScript(alias, old, expression, "a condition");
	}

	private Object convertedOrStopScript(String alias, @Nullable String old, @Nullable Object converted, String cause) {
		if (converted == null) {
			return StopScript.field(cause, old);
		}
		oldExpressions.put(alias, Objects.requireNonNull(old));
		return converted;
	}

	private String loop(OldStep step, List<Object> order) {
		String alias = aliases.claim(NodeType.LOOP.text());
		// Before the LOOP is entered: its items are read outside its rounds.
		String old = step.expression();
		LoopConversion loop = LoopConversion.of(old, new ReferenceConversion(scopes, size));
		block(alias, NodeType.LOOP, ITEMS, convertedOrStopScript(alias, old, loop.items(), "the items of a loop"));
		Map<String, Object> entry = entryOf(alias);
		entry.put(BODY, orderInside(step, alias, loop.source()));
		order.add(entry);
		return alias;
	}

	private void block(String alias, NodeType type, String field, Object value) {
		Map<String, Object> node = nodeOf(type);
		node.put(field, value);
		keep(alias, node);
	}

	private List<Object> orderInside(OldStep block, String alias, StepScopes.@Nullable LoopSource source) {
		scopes.enter(block, alias, source);
		List<Object> order = orderOf(block.steps());
		scopes.leave();
		return order;
	}

	/// Counts the node as it is now: the request of a method counts its own values.
	private void keep(String alias, Map<String, Object> node) {
		size.add(node);
		nodes.put(size.add(alias), node);
	}

	private String stopScript(String cause, List<Object> order) {
		String alias = addStopScript(cause);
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

	private static int numberOfGlobalWrites(@Nullable Object writes) {
		if (writes instanceof Map<?, ?> entries) {
			return entries.size();
		}
		return writes == null ? 0 : 1;
	}

}
