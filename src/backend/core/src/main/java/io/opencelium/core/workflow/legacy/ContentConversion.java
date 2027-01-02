package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.core.invoker.names.OldOperationNames;
import io.opencelium.core.workflow.rules.ConversionWarnings;
import io.opencelium.core.workflow.rules.OpenPlaceCause;
import io.opencelium.core.workflow.rules.StopScriptPlace;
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

	private final ResultSize size = new ResultSize();

	private final FieldBindings bindings;

	private final StepScopes scopes;

	private final Aliases aliases;

	private final NodeLines nodeLines;

	ContentConversion(FieldBindings bindings, List<OldStep> steps) {
		this.bindings = bindings;
		this.scopes = new StepScopes(steps);
		this.aliases = new Aliases(steps);
		this.nodeLines = new NodeLines(steps, aliases);
	}

	ResultSize size() {
		return size;
	}

	NodeLines nodeLines() {
		return nodeLines;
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

	/// The old text of the converted expression of an IF or a LOOP node, or null.
	@Nullable String oldExpressionOf(String alias) {
		return oldExpressions.get(alias);
	}

	/// The binding of a converted script, or null for each other value.
	@Nullable OldFieldBinding bindingOfTheCode(@Nullable Object converted) {
		return bindings.ofTheCode(converted);
	}

	/// 1 warning for each removed part of the nodes that stay: a repair can replace a node that had one.
	List<CheckResponse.Entry> warnings() {
		return removedParts.entries().stream().filter(warning -> nodes.containsKey(warning.alias())).toList();
	}

	/// Adds to what the 1 stop script before a node stands for, which gets the first cause of all of it. `missing` is
	/// the path below the node of a field that the node does not get, or null.
	void standBefore(String alias, OpenPlaceCause cause, @Nullable List<String> missing, @Nullable Object oldPart) {
		StopBefore stop = stopsBefore.computeIfAbsent(alias, _ -> new StopBefore(cause));
		stop.cause = OpenPlaceCause.first(stop.cause, cause);
		if (stop.isFull()) {
			return;
		}
		if (missing != null) {
			stop.add("Missing in " + alias + ": " + StopScriptPlace.pathBelowTheNode(missing));
		}
		nodeLines.of(oldPart).forEach(stop::add);
	}

	/// Writes the stop script before a node. Empty when there is nothing to stand for, or when the script node is there
	/// already. The caller puts a new one into the order.
	Optional<String> addStopScriptBefore(String alias) {
		StopBefore stop = stopsBefore.get(alias);
		if (stop == null) {
			return Optional.empty();
		}
		String code = StopScript.code(stop.cause, null, stop.lines);
		if (stop.script != null) {
			Map<String, Object> node = nodes.get(stop.script);
			size.remove(node.get(StopScript.CODE));
			node.put(StopScript.CODE, size.add(code));
			return Optional.empty();
		}
		stop.script = addStopScript(code);
		return Optional.of(stop.script);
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
			case WEBHOOK -> stopScript(OpenPlaceCause.WEBHOOK_STEP, oldPartOf(step), order);
			case UNKNOWN_METHOD, UNKNOWN_OPERATOR -> stopScript(OpenPlaceCause.UNKNOWN_STEP, oldPartOf(step), order);
			case IF -> condition(step, order);
			case LOOP -> loop(step, order);
		};
		Object aggregator = step.fields().get(DATA_AGGREGATOR);
		if (aggregator != null && !(aggregator instanceof Number number && number.doubleValue() == 0)) {
			removedParts.partRemoved(alias, List.of(DATA_AGGREGATOR));
		}
		Object jump = step.fields().get("jump");
		if (jump != null) {
			stopScript(OpenPlaceCause.JUMP, jump, order);
		}
		globalWritesOf(step.fields().get("globalWrites"))
			.forEach(write -> stopScript(OpenPlaceCause.GLOBAL_VARIABLE_WRITE, write, order));
	}

	private String method(OldStep step, NodeType type, List<Object> order) {
		String alias = Objects.requireNonNull(aliases.ofMethod(step));
		Map<String, Object> node = nodeOf(type);
		node.put(NAME, TextCut.cut(step.title(), WorkflowRules.NODE_NAME_MAX_LENGTH));
		if (type == NodeType.OPERATION) {
			node.put(WorkflowRules.CONNECTOR, placeOf(step));
			node.put(OPERATION, OldOperationNames.idOf(step.name()));
		}
		keep(alias, node);
		RequestConversion request = new RequestConversion(step.request(), bindings.targetOf(step),
				part -> removedParts.partRemoved(alias, part),
				(field, oldTexts) -> standBefore(alias, OpenPlaceCause.REFUSED, field, oldTexts), references());
		request.writeTo(node);
		// A stop script replaces a node without one of the 2 fields, so no reference can read it.
		if (RequestConversion.givesMethodAndUrl(step.request())) {
			scopes.converted(step, alias);
		}
		else {
			nodeLines.keep(node, oldPartOf(step));
		}
		addStopScriptBefore(alias).ifPresent(script -> order.add(entryOf(script)));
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
			return nodeLines.stopScript(OpenPlaceCause.CONDITION, null, step.rawExpression());
		}
		ReferenceConversion references = references();
		try {
			String expression = ConditionWriter.expressionOf(old, references);
			oldExpressions.put(alias, old);
			return expression;
		}
		catch (NoRuleException _) {
			return nodeLines.stopScript(ConditionWriter.causeOf(old, references), old, old);
		}
	}

	private String loop(OldStep step, List<Object> order) {
		String alias = aliases.claim(NodeType.LOOP.text());
		// Before the LOOP is entered: its items are read outside its rounds.
		String old = step.expression();
		LoopConversion loop = LoopConversion.of(old, references());
		Object items = loop.items();
		if (items != null) {
			oldExpressions.put(alias, Objects.requireNonNull(old));
		}
		block(alias, NodeType.LOOP, ITEMS,
				items != null ? items
						: nodeLines.stopScript(Objects.requireNonNull(loop.cause()), old, step.rawExpression()));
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

	private String stopScript(OpenPlaceCause cause, Object oldPart, List<Object> order) {
		String alias = addStopScript(StopScript.code(cause, null, nodeLines.of(oldPart)));
		order.add(entryOf(alias));
		return alias;
	}

	/// A script node holds no value of the file, which can be a credential.
	private String addStopScript(String code) {
		String alias = aliases.claim(NodeType.SCRIPT.text());
		Map<String, Object> node = nodeOf(NodeType.SCRIPT);
		node.put(StopScript.CODE, code);
		keep(alias, node);
		return alias;
	}

	private ReferenceConversion references() {
		return new ReferenceConversion(scopes, size, nodeLines);
	}

	/// The old part of a full step, for the nodes of the stop script that takes its place.
	private Object oldPartOf(OldStep step) {
		return FieldBindings.withBindings(step.fields(), bindings.targetOf(step));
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

	/// The old part of each write: an entry with its name, or the full value in another form.
	private static Stream<Object> globalWritesOf(@Nullable Object writes) {
		if (writes instanceof Map<?, ?> entries) {
			return entries.entrySet().stream().map(write -> Arrays.asList(write.getKey(), write.getValue()));
		}
		return Stream.ofNullable(writes);
	}

	/// The 1 stop script before a node. A later examination can add lines to it.
	private static final class StopBefore {

		private final Set<String> lines = new LinkedHashSet<>();

		private OpenPlaceCause cause;

		/// The alias of the script node, or null until it is written.
		private @Nullable String script;

		private int characters;

		private StopBefore(OpenPlaceCause cause) {
			this.cause = cause;
		}

		/// True when a code has no room for one more line. 1 query can have more than 1 million names.
		private boolean isFull() {
			return characters > WorkflowRules.CODE_MAX_CHARACTERS;
		}

		private void add(String line) {
			if (!isFull() && lines.add(line)) {
				characters += line.codePointCount(0, line.length());
			}
		}

	}

}
