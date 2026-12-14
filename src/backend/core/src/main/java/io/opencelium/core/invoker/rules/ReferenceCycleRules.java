package io.opencelium.core.invoker.rules;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Invoker;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.invoker.Request;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.execution.path.StepReference;

/**
 * The rule of the reference cycles: a chain of placeholders and step references from an item back to the same item.
 * The rule set makes a graph of the items and the authentication steps of the whole file, and each item on a cycle has
 * the error {@link CheckErrorCode#REFERENCE_CYCLE}, at the item and without an attribute. An item on 2 cycles has 1
 * error. An item that only leads to a cycle has none, and an authentication step on a cycle has none, because the
 * error names the items.
 * <p>
 * The edges of the graph:
 * <ul>
 * <li>A computed item refers to each item that a placeholder of its text names.</li>
 * <li>A step item refers to the authentication step of its step reference.</li>
 * <li>An authentication step refers to each item that a placeholder of its request names: in the URL, in the default
 * value of a parameter or of a field at each depth, also in {@code items}, and in the value of a header. The
 * responses of a step are no edge, because a response gives no value to the request of the step. The default value of
 * a public or protected item is no edge: the connector form gives the value.</li>
 * </ul>
 * A placeholder that names no item, and a step reference to a step that the file does not have, give no edge. 3
 * texts with their own error also give no edge: a text with an incorrect placeholder, a text of a request with a step
 * reference, and the text of a step item that is not 1 correct step reference, because the check cannot find the step
 * of such an item. A cycle through such a text shows after the user repairs the text. These texts do not stop the
 * search for the other cycles. A text with another error, for example a placeholder that names no item, keeps its
 * edges.
 * <p>
 * A file can have millions of items and references, so the search for the cycles is iterative and its time grows
 * linearly with the items and the references. The rule set reads a text a constant number of times, with
 * {@link PlaceholderText#examine} and {@link PlaceholderText#forEachName}, and it builds no collection from the
 * text. No error holds a part of it.
 */
final class ReferenceCycleRules implements RuleSet {

	/**
	 * No item: a text with correct placeholders only has the outcome {@code UNKNOWN_ITEM} exactly when it has at least
	 * 1 placeholder, because then each placeholder names an unknown item.
	 */
	private static final Set<String> NO_ITEMS = Set.of();

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		List<ConfigItem> items = invoker.config();
		List<Operation> steps = invoker.authentication() == null ? List.of() : invoker.authentication();
		// The nodes of the graph: the items from 0, and then the authentication steps.
		Map<String, Integer> itemNodes = new HashMap<>();
		for (int i = 0; i < items.size(); i++) {
			itemNodes.put(items.get(i).name(), i);
		}
		Map<String, Integer> stepNodes = new HashMap<>();
		for (int i = 0; i < steps.size(); i++) {
			stepNodes.put(steps.get(i).id(), items.size() + i);
		}
		Graph graph = new Graph(items.size() + steps.size());
		References references = new References(itemNodes, stepNodes, graph);
		for (int i = 0; i < items.size(); i++) {
			references.ofItem(i, items.get(i));
		}
		for (int i = 0; i < steps.size(); i++) {
			references.ofRequest(items.size() + i, steps.get(i).request());
		}
		graph.forEachNodeOnCycle(node -> {
			if (node < items.size()) {
				errors.add(items.get(node), CheckErrorCode.REFERENCE_CYCLE);
			}
		});
	}

	/** The edges of the items and of the requests of the steps, which the walk of 1 file puts into the graph. */
	private static final class References {

		private final Map<String, Integer> itemNodes;

		private final Map<String, Integer> stepNodes;

		private final Graph graph;

		References(Map<String, Integer> itemNodes, Map<String, Integer> stepNodes, Graph graph) {
			this.itemNodes = itemNodes;
			this.stepNodes = stepNodes;
			this.graph = graph;
		}

		void ofItem(int node, ConfigItem item) {
			ItemKind kind = ItemKind.of(item);
			if (kind == ItemKind.COMPUTED) {
				placeholders(node, item.value());
			}
			else if (kind == ItemKind.STEP && StepReference.read(item.value()) instanceof StepReference.Found found) {
				Integer step = stepNodes.get(found.reference().stepId());
				if (step != null) {
					graph.addEdge(node, step);
				}
			}
		}

		/** The request of a step: the texts that can hold a placeholder, the same as {@link PlaceholderAndUrlRules}. */
		void ofRequest(int node, Request request) {
			placeholders(node, request.url());
			for (Parameter parameter : orEmpty(request.params())) {
				value(node, parameter.value());
				items(node, parameter.items());
			}
			for (Header header : orEmpty(request.headers())) {
				if (header.value() != null) {
					placeholders(node, header.value());
				}
			}
			body(node, request.schema());
		}

		private void body(int node, Body body) {
			if (body == null) {
				return;
			}
			boolean graphql = Boolean.TRUE.equals(body.graphql());
			for (Field field : orEmpty(body.fields())) {
				field(node, field, graphql && PlaceholderAndUrlRules.GRAPHQL_QUERY.equals(field.name()));
			}
			items(node, body.items());
		}

		private void fields(int node, List<Field> fields) {
			for (Field field : orEmpty(fields)) {
				field(node, field, false);
			}
		}

		/** @param queryText {@code true} for the query of a GraphQL body, whose value is plain text */
		private void field(int node, Field field, boolean queryText) {
			if (!queryText) {
				value(node, field.value());
			}
			fields(node, field.fields());
			items(node, field.items());
		}

		private void items(int node, Items items) {
			if (items != null) {
				fields(node, items.fields());
				items(node, items.items());
			}
		}

		/** The value of a parameter or of a field is a text, or a number or a boolean, which has no placeholder. */
		private void value(int node, Object value) {
			if (value instanceof String text) {
				placeholders(node, text);
			}
		}

		/** An edge from the node to each item that a placeholder of the text names; none for an incorrect text. */
		private void placeholders(int node, String text) {
			if (PlaceholderText.examine(text, NO_ITEMS) != PlaceholderText.Outcome.UNKNOWN_ITEM) {
				return;
			}
			PlaceholderText.forEachName(text, name -> {
				Integer item = itemNodes.get(name);
				if (item != null) {
					graph.addEdge(node, item);
				}
			});
		}

		/** The list of an optional list element is {@code null} when the file does not give the element. */
		private static <T> List<T> orEmpty(List<T> list) {
			return list == null ? List.of() : list;
		}

	}

	/**
	 * A directed graph of the nodes 0 up to a count, in arrays of numbers, for the search of the nodes on a cycle. The
	 * edges of 1 node are a chain through the arrays: the graph builds no object for a node or an edge.
	 */
	private static final class Graph {

		private static final int NONE = -1;

		private static final int FIRST_CAPACITY = 16;

		/** For each node, the edge that comes first in its chain, or {@link #NONE}. */
		private final int[] firstEdge;

		/** For each edge, the next edge of the same node, or {@link #NONE}. */
		private int[] nextEdge = new int[FIRST_CAPACITY];

		/** For each edge, the node that it leads to. */
		private int[] target = new int[FIRST_CAPACITY];

		private int edges;

		Graph(int nodes) {
			firstEdge = new int[nodes];
			Arrays.fill(firstEdge, NONE);
		}

		void addEdge(int from, int to) {
			if (edges == target.length) {
				nextEdge = Arrays.copyOf(nextEdge, edges * 2);
				target = Arrays.copyOf(target, edges * 2);
			}
			target[edges] = to;
			nextEdge[edges] = firstEdge[from];
			firstEdge[from] = edges++;
		}

		/**
		 * Gives each node that is on a cycle, in no order: the nodes of each strongly connected component with more
		 * than 1 node, and a node with an edge to itself. The search of Tarjan, with its own stack in place of the
		 * recursion, so that a chain of 100,000 nodes cannot overflow the stack of the thread. Each node and each edge
		 * is visited once.
		 */
		void forEachNodeOnCycle(IntConsumer cycleNodes) {
			int count = firstEdge.length;
			int[] discovery = new int[count];
			int[] lowest = new int[count];
			int[] nextToVisit = firstEdge.clone();
			boolean[] onComponentStack = new boolean[count];
			int[] componentStack = new int[count];
			int componentStackSize = 0;
			int[] path = new int[count];
			int discovered = 0;
			for (int root = 0; root < count; root++) {
				if (discovery[root] != 0) {
					continue;
				}
				int depth = 0;
				discovery[root] = lowest[root] = ++discovered;
				componentStack[componentStackSize++] = root;
				onComponentStack[root] = true;
				path[depth++] = root;
				while (depth > 0) {
					int node = path[depth - 1];
					int edge = nextToVisit[node];
					if (edge != NONE) {
						nextToVisit[node] = nextEdge[edge];
						int next = target[edge];
						if (discovery[next] == 0) {
							discovery[next] = lowest[next] = ++discovered;
							componentStack[componentStackSize++] = next;
							onComponentStack[next] = true;
							path[depth++] = next;
						}
						else if (onComponentStack[next]) {
							lowest[node] = Math.min(lowest[node], discovery[next]);
						}
						continue;
					}
					depth--;
					if (depth > 0) {
						int parent = path[depth - 1];
						lowest[parent] = Math.min(lowest[parent], lowest[node]);
					}
					if (lowest[node] == discovery[node]) {
						boolean cyclic = componentStack[componentStackSize - 1] != node || hasEdgeToItself(node);
						int member;
						do {
							member = componentStack[--componentStackSize];
							onComponentStack[member] = false;
							if (cyclic) {
								cycleNodes.accept(member);
							}
						}
						while (member != node);
					}
				}
			}
		}

		private boolean hasEdgeToItself(int node) {
			for (int edge = firstEdge[node]; edge != NONE; edge = nextEdge[edge]) {
				if (target[edge] == node) {
					return true;
				}
			}
			return false;
		}

	}

}
