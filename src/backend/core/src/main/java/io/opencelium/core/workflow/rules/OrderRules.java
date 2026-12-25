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

/**
 * The rules of the order of a workflow. The order is a list of entries, and an entry names 1 node by its alias. The
 * type of the node gives the lists of its entry, and these lists hold entries too. The order names each node 1 time, in
 * {@value #MAX_LEVELS} levels or less.
 * <p>
 * The rules examine the entries in the lists of an entry also when that entry is incorrect, so that 1 wrong alias does
 * not hide the errors of a full block. A node inside an incorrect part of the order is not missing in the order: the
 * error of that part is sufficient.
 */
final class OrderRules {

	/** The largest number of levels: the entries of the order are the first level, and a list of an entry is 1 more. */
	static final int MAX_LEVELS = 20;

	private static final int MIN_BRANCHES = 2;

	private static final String ALIAS = "alias";

	private static final String THEN = "then";

	private static final String ELSE = "else";

	private static final String BODY = "body";

	/** The only list of an entry that holds lists of entries, and not entries. */
	private static final String BRANCHES = "branches";

	private static final Map<NodeType, FieldTable> FIELDS = Arrays.stream(NodeType.values())
		.collect(Collectors.toUnmodifiableMap(Function.identity(), OrderRules::fieldsOf));

	private final JsonPart nodes;

	private final Findings findings;

	/** The aliases of the entries that the examination already reached. */
	private final Set<String> reached = new HashSet<>();

	private OrderRules(JsonPart nodes, Findings findings) {
		this.nodes = nodes;
		this.findings = findings;
	}

	/** @param order the order of a draft, a list whose elements can be any JSON values */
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

	/**
	 * Gives the order to a rule that needs only the place of each node. The entries leave out each incorrect part: an
	 * entry whose node has no known type, with its lists, and each list that the type does not have. A node in such a
	 * part has no place, so the error of that part gives no second error. An entry of an alias that is already in the
	 * order stays.
	 *
	 * @param list  the order, a list of an entry or a branch; another JSON value has no entries
	 * @param nodes the nodes of the same draft
	 * @return the entries of the list with a known node type
	 */
	static List<OrderEntry> correctEntries(JsonPart list, JsonPart nodes) {
		return list.elements().flatMap(entry -> correctEntry(entry, nodes).stream()).toList();
	}

	/**
	 * Gives the order to a run, which must not leave out a part without a message as {@link #correctEntries} does.
	 *
	 * @param order the order of a draft
	 * @param nodes the nodes of the same draft
	 * @return the entries of the order; nothing when the order does not name each node exactly 1 time, when an entry names
	 *         an unknown node, and when {@link #correctEntries} leaves out the entry of a node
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

	/** @return the number of the entries together with the entries in their lists, at each depth */
	private static int numberOf(List<OrderEntry> entries) {
		return entries.stream().mapToInt(entry -> 1 + switch (entry) {
			case OrderEntry.Step _, OrderEntry.Script _ -> 0;
			case OrderEntry.If condition -> numberOf(condition.then()) + numberOf(condition.otherwise());
			case OrderEntry.Loop loop -> numberOf(loop.body());
			case OrderEntry.Parallel parallel -> parallel.branches().stream().mapToInt(OrderRules::numberOf).sum();
		}).sum();
	}

	/**
	 * @param part  an entry of the order, or a part of an entry
	 * @param nodes the nodes of the same draft
	 * @return the alias of the node that the entry names; {@code null} when the entry names no node of the workflow. A
	 * key of the nodes that is no correct alias also gives {@code null}: it can have 50,000 characters, and each error
	 * and each warning of the entry would repeat it.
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

	/** An entry is an element of a list. The only other elements in the order are the branches of a Parallel. */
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

	/**
	 * Adds each text with the key of an alias, at each depth in the part, also where the examination of the entries
	 * does not go: in an unknown field, in an incorrect list, and below the last level. The levels of the draft are in
	 * their limit, so the recursion has a limit too.
	 */
	private static void addAliases(JsonPart part, Collection<String> aliases) {
		if (part.at(ALIAS).value() instanceof String alias) {
			aliases.add(alias);
		}
		part.children().forEach(child -> addAliases(child, aliases));
	}

	/**
	 * @param list  the order, a list of an entry or a branch; another JSON value has no entries
	 * @param level the level of the entries in the list; the first level is 1
	 */
	private void entries(JsonPart list, int level) {
		if (level <= MAX_LEVELS) {
			list.elements().forEach(entry -> entry(entry, level));
		}
		else if (list.elements().findAny().isPresent()) {
			findings.add(list, CheckCode.ORDER_TOO_DEEP);
		}
	}

	/** An entry whose node has no known type has no error for its fields, because only the type gives the fields. */
	private void entry(JsonPart entry, int level) {
		if (!entry.isObject()) {
			findings.add(entry, CheckCode.WRONG_TYPE);
			return;
		}
		nodeOf(entry).flatMap(NodeRules::typeOf).ifPresent(type -> {
			FIELDS.get(type).examine(entry, findings);
			emptyBlocks(entry, type).forEach(block -> findings.addWarning(block, CheckCode.BLOCK_EMPTY));
		});
		listsOf(entry).forEach(list -> entries(list, level + 1));
	}

	/**
	 * Finds the node of an entry and names each error of the alias. When the nodes of the draft are no JSON object, the
	 * alias is not compared: the nodes have the error.
	 *
	 * @return the node that the entry names, also for a second entry of the node; empty without such a node
	 */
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

	/**
	 * The lists of entries in an entry, in the order of the body, so that the second entry of an alias is also the
	 * second one in the body. The type of the node has no effect here: a list that the type does not have can hold
	 * entries.
	 */
	private static Stream<JsonPart> listsOf(JsonPart entry) {
		return entry.children().flatMap(field -> switch ((String) field.step()) {
			case THEN, ELSE, BODY -> Stream.of(field);
			case BRANCHES -> field.elements();
			default -> Stream.empty();
		});
	}

	/**
	 * An IF is 1 block with 2 lists, because an IF often has nothing to do on 1 side. Each branch is its own block.
	 *
	 * @return the blocks of the entry that hold no node: the entry itself, or a branch
	 */
	private static Stream<JsonPart> emptyBlocks(JsonPart entry, NodeType type) {
		return switch (type) {
			case IF -> isEmptyList(entry.at(THEN)) && isEmptyList(entry.at(ELSE)) ? Stream.of(entry) : Stream.empty();
			case LOOP -> isEmptyList(entry.at(BODY)) ? Stream.of(entry) : Stream.empty();
			case PARALLEL -> entry.at(BRANCHES).elements().filter(OrderRules::isEmptyList);
			case OPERATION, REQUEST, SCRIPT -> Stream.empty();
		};
	}

	/** A missing list and a value that is no list have an error, so they are not empty lists and give no warning. */
	private static boolean isEmptyList(JsonPart list) {
		return list.isList() && list.elements().findAny().isEmpty();
	}

}
