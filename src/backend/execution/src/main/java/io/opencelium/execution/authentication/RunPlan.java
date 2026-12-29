package io.opencelium.execution.authentication;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.StepReference;
import io.opencelium.execution.request.RequestItemNames;
import io.opencelium.execution.request.SharedConnector;

record RunPlan(List<Planned> requests, Set<String> keptItems) {

	RunPlan {
		requests = List.copyOf(requests);
		// Not Set.copyOf: a person can choose many names with 1 hash code, and only a HashSet stays fast then.
		keptItems = Collections.unmodifiableSet(new HashSet<>(keptItems));
	}

	static RunPlan of(Set<String> itemNames, SharedConnector connector, Set<String> kept) {
		Discovery discovery = new Discovery(connector, kept);
		discovery.exploreFrom(itemNames);
		return new RunPlan(discovery.inOrder(), discovery.namedKeptItems());
	}

	List<Planned> steps() {
		return requests.subList(0, requests.size() - 1);
	}

	Planned last() {
		return requests.getLast();
	}

	List<Planned> keptSteps(RunPlan withoutKept) {
		if (keptItems.isEmpty()) {
			return List.of();
		}
		Set<String> sent = new HashSet<>();
		steps().forEach(planned -> sent.add(planned.stepId()));
		// Not Collections.disjoint: it can go through all kept items for each step.
		return withoutKept.steps()
			.stream()
			.filter(step -> !sent.contains(step.stepId())
					&& step.itemPaths().keySet().stream().anyMatch(keptItems::contains))
			.toList();
	}

	Set<String> lifetimeItems() {
		Set<String> names = new LinkedHashSet<>();
		requests.forEach(planned -> names.addAll(planned.lifetimes().keySet()));
		return names;
	}

	/** {@code stepId} and {@code step} are {@code null} for the last request. */
	record Planned(String stepId, Operation step, Map<String, InvokerPath> itemPaths,
			Map<String, ItemLifetime> lifetimes, boolean namesKeptItem) {

		Planned {
			itemPaths = Collections.unmodifiableMap(new LinkedHashMap<>(itemPaths));
			lifetimes = Collections.unmodifiableMap(new LinkedHashMap<>(lifetimes));
		}

		List<InvokerPath> valuePaths() {
			return List.copyOf(new LinkedHashSet<>(itemPaths.values()));
		}

		List<InvokerPath> lifetimePaths() {
			Set<InvokerPath> paths = new LinkedHashSet<>();
			lifetimes.values().forEach(lifetime -> {
				if (lifetime instanceof ItemLifetime.FromResponse fromResponse) {
					paths.add(fromResponse.path());
				}
			});
			return List.copyOf(paths);
		}

	}

	/**
	 * Many steps can name 1 computed item that names many step items. So these steps share the node of the item: a list
	 * of the step items for each step could fill the memory.
	 */
	private static final class Discovery {

		private static final String PRIVATE = "private";

		private final SharedConnector connector;

		private final Set<String> kept;

		private final Set<String> namedKeptItems = new HashSet<>();

		private final Node last = Node.ofRequest(null);

		private final Map<String, Node> steps = new HashMap<>();

		private final Map<String, Node> computedItems = new HashMap<>();

		private final Map<String, StepReference.Reading> readings = new HashMap<>();

		private final Map<String, Map<String, InvokerPath>> itemPaths = new HashMap<>();

		private final Map<String, Map<String, ItemLifetime>> lifetimes = new HashMap<>();

		private final Deque<Node> unexplored = new ArrayDeque<>();

		Discovery(SharedConnector connector, Set<String> kept) {
			this.connector = connector;
			// A HashSet and no immutable set, for the same reason as the kept items of the plan.
			this.kept = Collections.unmodifiableSet(new HashSet<>(kept));
		}

		void exploreFrom(Set<String> itemNames) {
			explore(last, itemNames);
			while (!unexplored.isEmpty()) {
				Node request = unexplored.poll();
				explore(request, RequestItemNames.of(request.step.request()));
			}
		}

		Set<String> namedKeptItems() {
			return namedKeptItems;
		}

		private void explore(Node request, Set<String> itemNames) {
			Deque<String> unread = new ArrayDeque<>();
			read(request, itemNames, unread);
			while (!unread.isEmpty()) {
				String name = unread.poll();
				read(computedItems.get(name), RequestItemNames.of(connector.item(name).value()), unread);
			}
		}

		private void read(Node node, Set<String> itemNames, Deque<String> unread) {
			List<Node> computed = new ArrayList<>();
			for (String name : itemNames) {
				ConfigItem item = connector.item(name);
				if (item == null || !PRIVATE.equals(item.access()) || item.value() == null) {
					continue;
				}
				StepReference.Reading reading = readings.computeIfAbsent(name, _ -> StepReference.read(item.value()));
				if (reading instanceof StepReference.Found found) {
					readStepItem(node, item, found.reference());
				}
				else {
					computed.add(computedItems.computeIfAbsent(name, _ -> {
						unread.add(name);
						return Node.ofComputedItem();
					}));
				}
			}
			node.needed.addAll(computed);
		}

		private void readStepItem(Node node, ConfigItem item, StepReference reference) {
			if (kept.contains(item.name())) {
				node.namesKeptItem = true;
				namedKeptItems.add(item.name());
				return;
			}
			Operation step = connector.step(reference.stepId());
			if (step == null) {
				return;
			}
			node.needed.add(steps.computeIfAbsent(step.id(), _ -> {
				Node request = Node.ofRequest(step);
				unexplored.add(request);
				return request;
			}));
			Map<String, InvokerPath> paths = itemPaths.computeIfAbsent(step.id(), _ -> new LinkedHashMap<>());
			if (paths.putIfAbsent(item.name(), reference.path()) == null) {
				ItemLifetime.of(item, step.id())
					.ifPresent(lifetime -> lifetimes.computeIfAbsent(step.id(), _ -> new LinkedHashMap<>())
						.put(item.name(), lifetime));
			}
		}

		List<Planned> inOrder() {
			List<Planned> ordered = new ArrayList<>();
			connector.inTheOrderOfTheInvoker(steps.keySet()).forEach(id -> visit(steps.get(id), ordered));
			visit(last, ordered);
			return ordered;
		}

		private void visit(Node first, List<Planned> ordered) {
			// No recursion: a long sequence of steps would overflow the stack of the thread.
			Deque<Frame> stack = new ArrayDeque<>();
			push(first, stack);
			while (!stack.isEmpty()) {
				Frame frame = stack.peek();
				if (frame.remaining().hasNext()) {
					push(frame.remaining().next(), stack);
					continue;
				}
				stack.pop();
				Node node = frame.node();
				node.noteKeptItemsOfComputedItems();
				if (node.isRequest) {
					ordered.add(plannedOf(node));
				}
			}
		}

		private static void push(Node node, Deque<Frame> stack) {
			if (!node.visited) {
				node.visited = true;
				stack.push(new Frame(node, node.needed.iterator()));
			}
		}

		private Planned plannedOf(Node request) {
			if (request == last) {
				return new Planned(null, null, Map.of(), Map.of(), request.namesKeptItem);
			}
			String id = request.step.id();
			return new Planned(id, request.step, itemPaths.get(id), lifetimes.getOrDefault(id, Map.of()),
					request.namesKeptItem);
		}

		private record Frame(Node node, Iterator<Node> remaining) {

		}

	}

	private static final class Node {

		private final boolean isRequest;

		private final Operation step;

		private final List<Node> needed = new ArrayList<>();

		private boolean namesKeptItem;

		private boolean visited;

		private Node(boolean isRequest, Operation step) {
			this.isRequest = isRequest;
			this.step = step;
		}

		static Node ofRequest(Operation step) {
			return new Node(true, step);
		}

		static Node ofComputedItem() {
			return new Node(false, null);
		}

		/** In a cycle, a request can miss a kept item here. The check of an invoker refuses a cycle. */
		void noteKeptItemsOfComputedItems() {
			namesKeptItem = namesKeptItem || needed.stream().anyMatch(node -> !node.isRequest && node.namesKeptItem);
		}

	}

}
