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

/**
 * The requests of 1 run of the authentication steps in the order that the run sends them: each authentication step that
 * the last request needs, then the last request. The plan knows the last request only by the items that it names: it can be
 * the operation of a connector test or the request of a node.
 * <p>
 * A request needs a step when it names a step item of that step, directly or through a computed item, and also when
 * the request of a needed step does. Only a step item that a request of the run names gets a value path, so a step
 * item that no request names gives no failure. A step reference to a step that the list lacks gives no step. A step
 * is sent after each step that its request needs; steps without such an order keep the order of the invoker list. When a
 * request needs steps that come later in this list, the steps of its step items go first, in the order of its texts, and
 * then the steps of each of its computed items, in the same way. A cycle of step references, which the check of an
 * invoker refuses, is cut at the step or the computed item that closes it.
 * <p>
 * A step item of a given set counts as kept: a request that names it gets the kept value and needs no step for it, so
 * the plan has no step that only kept items need, and no path for a kept item. Each request of the plan notes whether it
 * names a kept item itself, directly or through a computed item, so that the run knows which request used a kept
 * value. A step item with a {@code lifetime} also gets its lifetime: a fixed number of seconds, or the path of the
 * number in the response of its step.
 * <p>
 * The invoker can have many items and steps, so the search is iterative and reads each text a constant number of times. It
 * finds an item and a step by its name, so it reads only the ones that the last request needs. Many steps can name 1
 * computed item that names many step items, so the plan never makes a list of the step items for each step: its time and
 * its memory grow with the number of the references.
 *
 * @param requests  each request of the run in the order to send it; the last one is the last request, which has no step
 * @param keptItems the kept step items that the requests of the run name, directly or through a computed item
 */
record RunPlan(List<Planned> requests, Set<String> keptItems) {

	RunPlan {
		requests = List.copyOf(requests);
		// Not Set.copyOf: an OpenCelium user can choose many names with 1 hash code, and only a HashSet stays fast then.
		keptItems = Collections.unmodifiableSet(new HashSet<>(keptItems));
	}

	/**
	 * The work depends on the items and the steps that the last request needs, and not on the number of all of them.
	 *
	 * @param itemNames the name of each item that a placeholder of the last request names
	 * @param connector the items and the authentication steps of the invoker
	 * @param kept      the names of the step items whose values the run already has: a request needs no step for them
	 * @return the plan of the run without the steps that only the kept items need
	 */
	static RunPlan of(Set<String> itemNames, SharedConnector connector, Set<String> kept) {
		Discovery discovery = new Discovery(connector, kept);
		discovery.exploreFrom(itemNames);
		return new RunPlan(discovery.inOrder(), discovery.namedKeptItems());
	}

	/** @return each request of the run except the last one: the authentication steps in the order to send them */
	List<Planned> steps() {
		return requests.subList(0, requests.size() - 1);
	}

	/** @return the last request: the operation of a connector test or the request of a node */
	Planned last() {
		return requests.getLast();
	}

	/**
	 * Finds the steps that a kept value made unnecessary. A step is such a step when this plan, which has kept step
	 * items, has no request for it, and a request of this plan names a kept step item of it. A step that only another
	 * kept step needs is none of them, because no request of this plan needs it.
	 *
	 * @param withoutKept the plan of the same last request, steps and config without kept step items
	 * @return the steps that the plan without kept items sends and this plan does not, which a kept value stands in for,
	 *         in the order of the plan without kept items
	 */
	List<Planned> keptSteps(RunPlan withoutKept) {
		if (keptItems.isEmpty()) {
			return List.of();
		}
		Set<String> sent = new HashSet<>();
		steps().forEach(planned -> sent.add(planned.stepId()));
		// Not Collections.disjoint: it goes through all kept items for each step.
		return withoutKept.steps()
			.stream()
			.filter(step -> !sent.contains(step.stepId())
					&& step.itemPaths().keySet().stream().anyMatch(keptItems::contains))
			.toList();
	}

	/**
	 * @return the name of each step item with a lifetime that a request of the run names and that is not kept: the items
	 *         whose values a new response of a step can give to the connector session
	 */
	Set<String> lifetimeItems() {
		Set<String> names = new LinkedHashSet<>();
		requests.forEach(planned -> names.addAll(planned.lifetimes().keySet()));
		return names;
	}

	/**
	 * 1 request of the run.
	 *
	 * @param stepId        the ID of the authentication step; {@code null} for the last request
	 * @param step          the authentication step, with its request and its responses; {@code null} for the last request
	 * @param itemPaths     the path of the step reference of each step item of this step that a request of the run names
	 *                      and that is not kept, by item name; empty for the last request
	 * @param lifetimes     the lifetime of each step item of {@code itemPaths} that has one, by item name
	 * @param namesKeptItem {@code true} when this request names a kept step item itself, directly or through a computed
	 *                      item; {@code false} when only another request names one
	 */
	record Planned(String stepId, Operation step, Map<String, InvokerPath> itemPaths,
			Map<String, ItemLifetime> lifetimes, boolean namesKeptItem) {

		Planned {
			itemPaths = Collections.unmodifiableMap(new LinkedHashMap<>(itemPaths));
			lifetimes = Collections.unmodifiableMap(new LinkedHashMap<>(lifetimes));
		}

		/** @return each path 1 time, in the order of the items: the paths that the request client reads */
		List<InvokerPath> valuePaths() {
			return List.copyOf(new LinkedHashSet<>(itemPaths.values()));
		}

		/**
		 * @return each path of a lifetime that the response gives, 1 time: the optional paths that the request client
		 *         reads, because a response without a lifetime fails no step
		 */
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
	 * The search for the needed steps and for the order of their requests. It makes a graph: a request leads to the steps of
	 * its step items and to its computed items, and a computed item leads to the ones of its text. The requests that name 1
	 * computed item share its node, so the graph has 1 edge for each reference in a text.
	 */
	private static final class Discovery {

		private static final String PRIVATE = "private";

		private final SharedConnector connector;

		/** The step items whose values the run already has. */
		private final Set<String> kept;

		/** The kept step items that a request of the run names. */
		private final Set<String> namedKeptItems = new HashSet<>();

		/** The node of the last request. */
		private final Node last = Node.ofRequest(null);

		/** The node of each needed step, by step ID. */
		private final Map<String, Node> steps = new HashMap<>();

		/** The node of each needed computed item, by item name. */
		private final Map<String, Node> computedItems = new HashMap<>();

		/** What the text of each needed private item is, by item name, so that the search reads it 1 time. */
		private final Map<String, StepReference.Reading> readings = new HashMap<>();

		/** For each needed step, by step ID, the path of each of its step items that is named. */
		private final Map<String, Map<String, InvokerPath>> itemPaths = new HashMap<>();

		/** For each needed step, the lifetime of each of its named step items that has one. */
		private final Map<String, Map<String, ItemLifetime>> lifetimes = new HashMap<>();

		/** The needed steps whose requests the search has not read yet. */
		private final Deque<Node> unexplored = new ArrayDeque<>();

		Discovery(SharedConnector connector, Set<String> kept) {
			this.connector = connector;
			// A HashSet and no immutable set, for the same reason as the kept items of the plan.
			this.kept = Collections.unmodifiableSet(new HashSet<>(kept));
		}

		/** Finds each step that these items need, and each step that the request of a needed step needs. */
		void exploreFrom(Set<String> itemNames) {
			explore(last, itemNames);
			while (!unexplored.isEmpty()) {
				Node request = unexplored.poll();
				explore(request, RequestItemNames.of(request.step.request()));
			}
		}

		/** @return the kept step items that a request of the run names */
		Set<String> namedKeptItems() {
			return namedKeptItems;
		}

		/**
		 * Reads the items that a request names, and each computed item behind them that no earlier request needed.
		 *
		 * @param itemNames the name of each item that a placeholder of the request names
		 */
		private void explore(Node request, Set<String> itemNames) {
			Deque<String> unread = new ArrayDeque<>();
			read(request, itemNames, unread);
			while (!unread.isEmpty()) {
				String name = unread.poll();
				read(computedItems.get(name), RequestItemNames.of(connector.item(name).value()), unread);
			}
		}

		/**
		 * Notes what the request or the text of a node names: the steps of its step items, and then its computed items. A
		 * private item whose text is not 1 step reference is a computed item, and the placeholders of its text name the
		 * items that it needs.
		 *
		 * @param unread gets the name of each computed item that has no node yet
		 */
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

		/** A kept item needs no step, so it is no part of the graph, and a step that the list lacks is none either. */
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

		/**
		 * The needed steps with the paths of their step items, each step after the steps that its request needs, and then
		 * the last request. The walk follows the order of the invoker, so the steps that no order separates keep the order
		 * of the list.
		 */
		List<Planned> inOrder() {
			List<Planned> ordered = new ArrayList<>();
			connector.inTheOrderOfTheInvoker(steps.keySet()).forEach(id -> visit(steps.get(id), ordered));
			visit(last, ordered);
			return ordered;
		}

		/** The search in depth with its own stack, so that a long chain of steps cannot overflow the stack of the thread. */
		private void visit(Node first, List<Planned> ordered) {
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

		/** A node of the search in depth and the nodes behind it that the search has not seen yet. */
		private record Frame(Node node, Iterator<Node> remaining) {

		}

	}

	/** A request of the run or a computed item, with the steps and the computed items that its texts name. */
	private static final class Node {

		private final boolean isRequest;

		/** The step of a request; {@code null} for the last request and for a computed item. */
		private final Operation step;

		private final List<Node> needed = new ArrayList<>();

		/** {@code true} when a text names a kept step item, and after the visit also when a computed item of it does. */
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

		/**
		 * The visit of the computed items comes before this call, but not in a cycle: there a request can miss a kept item. The
		 * check of an invoker refuses a cycle. A kept item of another request does not count.
		 */
		void noteKeptItemsOfComputedItems() {
			namesKeptItem = namesKeptItem || needed.stream().anyMatch(node -> !node.isRequest && node.namesKeptItem);
		}

	}

}
