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

final class ReferenceCycleRules implements RuleSet {

	/** Without item names, the outcome is {@code UNKNOWN_ITEM} exactly for a correct text with a placeholder. */
	private static final Set<String> NO_ITEMS = Set.of();

	@Override
	public void examine(Invoker invoker, RuleErrors errors) {
		List<ConfigItem> items = invoker.config();
		List<Operation> steps = invoker.authentication() == null ? List.of() : invoker.authentication();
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

		/**
		 * Must read the same texts of a request as {@link PlaceholderAndUrlRules}: a text that is missing here can hide
		 * a cycle. The responses are no edge: they give no value to the request.
		 */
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

		private void value(int node, Object value) {
			if (value instanceof String text) {
				placeholders(node, text);
			}
		}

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

		private static <T> List<T> orEmpty(List<T> list) {
			return list == null ? List.of() : list;
		}

	}

	/** In arrays of numbers: a file can have millions of placeholders, and each one can be an edge. */
	private static final class Graph {

		private static final int NONE = -1;

		private static final int FIRST_CAPACITY = 16;

		private final int[] firstEdge;

		private int[] nextEdge = new int[FIRST_CAPACITY];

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
		 * The search of Tarjan with its own stack: with a recursion, a chain of 100,000 items could overflow the stack
		 * of the thread.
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
