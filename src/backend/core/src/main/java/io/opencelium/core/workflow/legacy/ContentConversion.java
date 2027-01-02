package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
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
import io.opencelium.core.workflow.rules.OpenPlaceCause;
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

	private final Map<String, StopBefore> stopsBefore = new HashMap<>();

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

	/// 1 warning for each removed part of the nodes that stay: a repair can replace a node that had one.
	List<CheckResponse.Entry> warnings() {
		return removedParts.entries().stream().filter(warning -> nodes.containsKey(warning.alias())).toList();
	}

	/// Adds a script node, which the caller puts into the order. Its code holds no text of the file, which can be a
	/// credential.
	String addStopScript(OpenPlaceCause cause) {
		String alias = aliases.claim(NodeType.SCRIPT.text());
		Map<String, Object> node = nodeOf(NodeType.SCRIPT);
		node.put(StopScript.CODE, StopScript.code(cause, null));
		keep(alias, node);
		return alias;
	}

	/// Empty when the node has such a script node: 1 stop before a node is sufficient, and it gets the first cause of
	/// all that it stands for. The caller puts a new one into the order.
	Optional<String> addStopScriptBefore(String alias, OpenPlaceCause cause) {
		StopBefore known = stopsBefore.get(alias);
		if (known == null) {
			String script = addStopScript(cause);
			stopsBefore.put(alias, new StopBefore(script, cause));
			return Optional.of(script);
		}
		OpenPlaceCause first = OpenPlaceCause.first(known.cause(), cause);
		if (first != known.cause()) {
			String code = size.add(StopScript.code(first, null));
			size.remove(nodes.get(known.script()).put(StopScript.CODE, code));
			stopsBefore.put(alias, new StopBefore(known.script(), first));
		}
		return Optional.empty();
	}

	boolean isConvertedCode(@Nullable Object value) {
		return bindings.oldCodeOf(value) != null;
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
			case WEBHOOK -> stopScript(OpenPlaceCause.WEBHOOK_STEP, order);
			case UNKNOWN_METHOD, UNKNOWN_OPERATOR -> stopScript(OpenPlaceCause.UNKNOWN_STEP, order);
			case IF -> condition(step, order);
			case LOOP -> loop(step, order);
		};
		Object aggregator = step.fields().get(DATA_AGGREGATOR);
		if (aggregator != null && !(aggregator instanceof Number number && number.doubleValue() == 0)) {
			removedParts.partRemoved(alias, List.of(DATA_AGGREGATOR));
		}
		if (step.fields().get("jump") != null) {
			stopScript(OpenPlaceCause.JUMP, order);
		}
		for (int i = numberOfGlobalWrites(step.fields().get("globalWrites")); i > 0; i--) {
			stopScript(OpenPlaceCause.GLOBAL_VARIABLE_WRITE, order);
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
			addStopScriptBefore(alias, OpenPlaceCause.REFUSED).ifPresent(script -> order.add(entryOf(script)));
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
		if (old == null) {
			return StopScript.field(OpenPlaceCause.CONDITION, null);
		}
		ReferenceConversion references = new ReferenceConversion(scopes, size);
		try {
			String expression = ConditionWriter.expressionOf(old, references);
			oldExpressions.put(alias, old);
			return expression;
		}
		catch (NoRuleException _) {
			return StopScript.field(ConditionWriter.causeOf(old, references), old);
		}
	}

	private String loop(OldStep step, List<Object> order) {
		String alias = aliases.claim(NodeType.LOOP.text());
		// Before the LOOP is entered: its items are read outside its rounds.
		String old = step.expression();
		LoopConversion loop = LoopConversion.of(old, new ReferenceConversion(scopes, size));
		Object items = loop.items();
		if (items != null) {
			oldExpressions.put(alias, Objects.requireNonNull(old));
		}
		block(alias, NodeType.LOOP, ITEMS,
				items != null ? items : StopScript.field(Objects.requireNonNull(loop.cause()), old));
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

	private String stopScript(OpenPlaceCause cause, List<Object> order) {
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

	private record StopBefore(String script, OpenPlaceCause cause) {
	}

}
