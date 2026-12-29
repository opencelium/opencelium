package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.opencelium.common.workflow.Alias;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.common.workflow.OrderEntry;

import static io.opencelium.core.workflow.rules.FieldTable.Field.necessary;

final class OrderRules {

	static final int MAX_LEVELS = 20;

	private static final int MIN_BRANCHES = 2;

	private static final String ALIAS = "alias";

	private static final String THEN = "then";

	private static final String ELSE = "else";

	private static final String BODY = "body";

	private static final String BRANCHES = "branches";

	private static final Map<NodeType, FieldTable> FIELDS = Arrays.stream(NodeType.values())
		.collect(Collectors.toUnmodifiableMap(Function.identity(), OrderRules::fieldsOf));

	private final JsonPart nodes;

	private final Findings findings;

	private final Set<String> reached = new HashSet<>();

	private OrderRules(JsonPart nodes, Findings findings) {
		this.nodes = nodes;
		this.findings = findings;
	}

	static void examine(JsonPart order, Findings findings) {
		JsonPart nodes = order.parent().at(WorkflowRules.NODES);
		new OrderRules(nodes, findings).entries(order, 1);
		if (nodes.isObject()) {
			Set<String> named = new HashSet<>();
			addAliases(order, named);
			nodes.children()
				.filter(node -> !named.contains(node.step()))
				.forEach(node -> findings.add(node, CheckCode.NODE_NOT_IN_ORDER));
		}
	}

	static void emptyBlocks(JsonPart order, Findings findings) {
		emptyBlocksIn(order, order.parent().at(WorkflowRules.NODES), 1, findings);
	}

	private static void emptyBlocksIn(JsonPart list, JsonPart nodes, int level, Findings findings) {
		if (level > MAX_LEVELS) {
			return;
		}
		list.elements().filter(JsonPart::isObject).forEach(entry -> {
			if (entry.at(ALIAS).value() instanceof String alias) {
				NodeRules.typeOf(nodes.at(alias))
					.stream()
					.flatMap(type -> emptyBlocksOf(entry, type))
					.forEach(block -> findings.addWarning(block, CheckCode.BLOCK_EMPTY));
			}
			listsOf(entry).forEach(inner -> emptyBlocksIn(inner, nodes, level + 1, findings));
		});
	}

	static List<OrderEntry> correctEntries(JsonPart list, JsonPart nodes) {
		return list.elements().flatMap(entry -> correctEntry(entry, nodes).stream()).toList();
	}

	/**
	 * A run must not leave out a node without a message, as {@link #correctEntries} does: another version of core can
	 * have saved a node type that this version does not know.
	 */
	static Optional<List<OrderEntry>> completeEntries(JsonPart order, JsonPart nodes) {
		List<String> named = new ArrayList<>();
		addAliases(order, named);
		boolean namesEachNode = named.stream()
			.sorted()
			.toList()
			.equals(nodes.children().map(node -> (String) node.step()).sorted().toList());
		List<OrderEntry> entries = correctEntries(order, nodes);
		return namesEachNode && numberOf(entries) == named.size() ? Optional.of(entries) : Optional.empty();
	}

	private static int numberOf(List<OrderEntry> entries) {
		return entries.stream().mapToInt(entry -> 1 + switch (entry) {
			case OrderEntry.Step _, OrderEntry.Script _ -> 0;
			case OrderEntry.If condition -> numberOf(condition.then()) + numberOf(condition.otherwise());
			case OrderEntry.Loop loop -> numberOf(loop.body());
			case OrderEntry.Parallel parallel -> parallel.branches().stream().mapToInt(OrderRules::numberOf).sum();
		}).sum();
	}

	/**
	 * An incorrect alias gives {@code null}: it can have 50,000 characters, and the limit of {@link Findings} for the
	 * JSON Pointers does not count it.
	 */
	static String aliasOf(JsonPart part, JsonPart nodes) {
		return part.path()
			.reversed()
			.stream()
			.filter(OrderRules::isEntry)
			.findFirst()
			.map(entry -> entry.at(ALIAS).value() instanceof String alias && nodes.has(alias)
					&& Alias.isAlias(alias) ? alias : null)
			.orElse(null);
	}

	private static Optional<OrderEntry> correctEntry(JsonPart entry, JsonPart nodes) {
		if (!(entry.at(ALIAS).value() instanceof String alias)) {
			return Optional.empty();
		}
		return NodeRules.typeOf(nodes.at(alias)).map(type -> switch (type) {
			case OPERATION, REQUEST -> new OrderEntry.Step(alias);
			case SCRIPT -> new OrderEntry.Script(alias);
			case IF -> new OrderEntry.If(alias, correctEntries(entry.at(THEN), nodes),
					correctEntries(entry.at(ELSE), nodes));
			case LOOP -> new OrderEntry.Loop(alias, correctEntries(entry.at(BODY), nodes));
			case PARALLEL -> new OrderEntry.Parallel(alias,
					entry.at(BRANCHES).elements().map(branch -> correctEntries(branch, nodes)).toList());
		});
	}

	private static boolean isEntry(JsonPart part) {
		return part.step() instanceof Integer && !BRANCHES.equals(part.parent().step());
	}

	private static FieldTable fieldsOf(NodeType type) {
		FieldTable each = FieldTable.of(necessary(ALIAS, ValueRules::anyText));
		return switch (type) {
			case OPERATION, REQUEST, SCRIPT -> each;
			case IF -> each.with(necessary(THEN, ValueRules::anyList), necessary(ELSE, ValueRules::anyList));
			case LOOP -> each.with(necessary(BODY, ValueRules::anyList));
			case PARALLEL -> each.with(necessary(BRANCHES, ValueRules.list(OrderRules::branches)));
		};
	}

	private static void branches(JsonPart branches, Findings findings) {
		if (branches.elements().count() < MIN_BRANCHES) {
			findings.add(branches, CheckCode.OUTSIDE_LIMITS);
		}
		branches.elements().forEach(branch -> ValueRules.anyList(branch, findings));
	}

	private static void addAliases(JsonPart part, Collection<String> aliases) {
		if (part.at(ALIAS).value() instanceof String alias) {
			aliases.add(alias);
		}
		part.children().forEach(child -> addAliases(child, aliases));
	}

	private void entries(JsonPart list, int level) {
		if (level <= MAX_LEVELS) {
			list.elements().forEach(entry -> entry(entry, level));
		}
		else if (list.elements().findAny().isPresent()) {
			findings.add(list, CheckCode.ORDER_TOO_DEEP);
		}
	}

	private void entry(JsonPart entry, int level) {
		if (!entry.isObject()) {
			findings.add(entry, CheckCode.WRONG_TYPE);
			return;
		}
		nodeOf(entry).flatMap(NodeRules::typeOf).ifPresent(type -> FIELDS.get(type).examine(entry, findings));
		listsOf(entry).forEach(list -> entries(list, level + 1));
	}

	private Optional<JsonPart> nodeOf(JsonPart entry) {
		JsonPart alias = entry.at(ALIAS);
		if (!entry.has(ALIAS)) {
			findings.add(alias, CheckCode.MISSING_FIELD);
			return Optional.empty();
		}
		Optional<String> text = ValueRules.text(alias, findings);
		if (text.isEmpty() || !nodes.isObject()) {
			return Optional.empty();
		}
		if (!nodes.has(text.get())) {
			findings.add(alias, CheckCode.ALIAS_UNKNOWN);
			return Optional.empty();
		}
		if (!reached.add(text.get())) {
			findings.add(alias, CheckCode.ALIAS_REPEATED);
		}
		return Optional.of(nodes.at(text.get()));
	}

	private static Stream<JsonPart> listsOf(JsonPart entry) {
		return entry.children().flatMap(field -> switch ((String) field.step()) {
			case THEN, ELSE, BODY -> Stream.of(field);
			case BRANCHES -> field.elements();
			default -> Stream.empty();
		});
	}

	private static Stream<JsonPart> emptyBlocksOf(JsonPart entry, NodeType type) {
		return switch (type) {
			case IF -> isEmptyList(entry.at(THEN)) && isEmptyList(entry.at(ELSE)) ? Stream.of(entry) : Stream.empty();
			case LOOP -> isEmptyList(entry.at(BODY)) ? Stream.of(entry) : Stream.empty();
			case PARALLEL -> entry.at(BRANCHES).elements().filter(OrderRules::isEmptyList);
			case OPERATION, REQUEST, SCRIPT -> Stream.empty();
		};
	}

	private static boolean isEmptyList(JsonPart list) {
		return list.isList() && list.elements().findAny().isEmpty();
	}

}
