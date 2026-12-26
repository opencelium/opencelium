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
 * is sent after each step that its request needs; steps without such an order keep the order of the invoker list, and
 * a cycle of step references, which the check of an invoker refuses, is cut at the step that closes it.
 * <p>
 * A step item of a given set counts as kept: a request that names it gets the kept value and needs no step for it, so
 * the plan has no step that only kept items need, and no path for a kept item. Each request of the plan notes the kept
 * items that it names itself, directly or through a computed item, so that the run knows which request used a kept
 * value. A step item with a {@code lifetime} also gets its lifetime: a fixed number of seconds, or the path of the
 * number in the response of its step.
 * <p>
 * The invoker can have many items and steps, so the search is iterative and reads each text a constant number of times. It
 * finds an item and a step by its name, so it reads only the ones that the last request needs.
 *
 * @param requests each request of the run in the order to send it; the last one is the last request, which has no step
 */
record RunPlan(List<Planned> requests) {

	RunPlan {
		requests = List.copyOf(requests);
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
		List<Planned> requests = new ArrayList<>(discovery.inOrder());
		requests.add(new Planned(null, null, Map.of(), Map.of(), discovery.keptNamedByTheLastRequest()));
		return new RunPlan(requests);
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
		Set<String> keptItems = new HashSet<>();
		requests.forEach(planned -> keptItems.addAll(planned.keptItems()));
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
	 * @param stepId    the ID of the authentication step; {@code null} for the last request
	 * @param step      the authentication step, with its request and its responses; {@code null} for the last request
	 * @param itemPaths the path of the step reference of each step item of this step that a request of the run names and
	 *                  that is not kept, by item name; empty for the last request
	 * @param lifetimes the lifetime of each step item of {@code itemPaths} that has one, by item name
	 * @param keptItems the kept step items that this request names itself, directly or through a computed item; not the
	 *                  items that another request names
	 */
	record Planned(String stepId, Operation step, Map<String, InvokerPath> itemPaths,
			Map<String, ItemLifetime> lifetimes, Set<String> keptItems) {

		Planned {
			itemPaths = Collections.unmodifiableMap(new LinkedHashMap<>(itemPaths));
			lifetimes = Collections.unmodifiableMap(new LinkedHashMap<>(lifetimes));
			// Not Set.copyOf: an OpenCelium user can choose many names with 1 hash code, and only a HashSet stays fast then.
			keptItems = Collections.unmodifiableSet(new HashSet<>(keptItems));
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

	/** The search for the needed steps and for the order of their requests. */
	private static final class Discovery {

		private static final String PRIVATE = "private";

		private final SharedConnector connector;

		/** The step items whose values the run already has. */
		private final Set<String> kept;

		/** The kept step items that the last request names. */
		private final Set<String> keptOfTheLastRequest = new LinkedHashSet<>();

		/** For each needed step, the kept step items that its request names. */
		private final Map<String, Set<String>> keptOfSteps = new HashMap<>();

		/** For each needed step, by step ID in the order of discovery, the path of each of its step items that is named. */
		private final Map<String, Map<String, InvokerPath>> itemPaths = new LinkedHashMap<>();

		/** For each needed step, the lifetime of each of its named step items that has one. */
		private final Map<String, Map<String, ItemLifetime>> lifetimes = new HashMap<>();

		/** For each needed step, the IDs of the steps that its request needs. */
		private final Map<String, Set<String>> dependencies = new HashMap<>();

		/** The needed steps whose requests the search has not read yet. */
		private final Deque<String> unexplored = new ArrayDeque<>();

		Discovery(SharedConnector connector, Set<String> kept) {
			this.connector = connector;
			// A HashSet and no immutable set, for the same reason as the kept items of a request.
			this.kept = Collections.unmodifiableSet(new HashSet<>(kept));
		}

		/** Finds each step that these items need, and each step that the request of a needed step needs. */
		void exploreFrom(Set<String> itemNames) {
			explore(itemNames, null);
			while (!unexplored.isEmpty()) {
				String id = unexplored.poll();
				explore(RequestItemNames.of(connector.step(id).request()), id);
			}
		}

		/** @return the kept step items that the last request names */
		Set<String> keptNamedByTheLastRequest() {
			return keptOfTheLastRequest;
		}

		/**
		 * Notes the step items that a request names, with their steps. A kept item needs no step, so it is no part of
		 * the search; the request notes it as a kept item that it names.
		 *
		 * @param itemNames the name of each item that a placeholder of the request names
		 * @param owner     the ID of the step whose request it is; {@code null} for the last request
		 */
		private void explore(Set<String> itemNames, String owner) {
			stepItemsNamedBy(itemNames).forEach((name, reference) -> {
				if (kept.contains(name)) {
					keptNamedBy(owner).add(name);
					return;
				}
				Operation step = connector.step(reference.stepId());
				if (step == null) {
					return;
				}
				if (!itemPaths.containsKey(step.id())) {
					itemPaths.put(step.id(), new LinkedHashMap<>());
					unexplored.add(step.id());
				}
				itemPaths.get(step.id()).put(name, reference.path());
				ItemLifetime.of(connector.item(name), step.id())
					.ifPresent(lifetime -> lifetimes.computeIfAbsent(step.id(), id -> new LinkedHashMap<>())
						.put(name, lifetime));
				if (owner != null) {
					dependencies.computeIfAbsent(owner, id -> new LinkedHashSet<>()).add(step.id());
				}
			});
		}

		/** The kept step items that the request of the step names, or the last request for no owner. */
		private Set<String> keptNamedBy(String owner) {
			return owner == null ? keptOfTheLastRequest : keptOfSteps.computeIfAbsent(owner, id -> new LinkedHashSet<>());
		}

		/**
		 * The step items that a request with these items names, directly or through a computed item, with their step
		 * references. A private item whose text is not 1 step reference is a computed item, and the placeholders of its
		 * text name the items that it needs.
		 */
		private Map<String, StepReference> stepItemsNamedBy(Set<String> itemNames) {
			Map<String, StepReference> named = new LinkedHashMap<>();
			Deque<String> pending = new ArrayDeque<>(itemNames);
			Set<String> read = new HashSet<>();
			while (!pending.isEmpty()) {
				String name = pending.poll();
				ConfigItem item = connector.item(name);
				if (!read.add(name) || item == null || !PRIVATE.equals(item.access()) || item.value() == null) {
					continue;
				}
				if (StepReference.read(item.value()) instanceof StepReference.Found found) {
					named.put(name, found.reference());
				}
				else {
					pending.addAll(RequestItemNames.of(item.value()));
				}
			}
			return named;
		}

		/**
		 * The needed steps with the paths of their step items, each step after the steps that its request needs. The
		 * walk follows the order of the invoker, so the steps that no order separates keep the order of the list.
		 */
		List<Planned> inOrder() {
			List<Planned> ordered = new ArrayList<>();
			Set<String> visited = new HashSet<>();
			for (String id : connector.inTheOrderOfTheInvoker(itemPaths.keySet())) {
				if (visited.add(id)) {
					visit(id, visited, ordered);
				}
			}
			return ordered;
		}

		/** The search in depth with its own stack, so that a long chain of steps cannot overflow the stack of the thread. */
		private void visit(String first, Set<String> visited, List<Planned> ordered) {
			Deque<Frame> stack = new ArrayDeque<>();
			stack.push(new Frame(first, dependenciesOf(first)));
			while (!stack.isEmpty()) {
				Frame frame = stack.peek();
				if (frame.remaining().hasNext()) {
					String dependency = frame.remaining().next();
					if (visited.add(dependency)) {
						stack.push(new Frame(dependency, dependenciesOf(dependency)));
					}
				}
				else {
					stack.pop();
					ordered.add(new Planned(frame.id(), connector.step(frame.id()), itemPaths.get(frame.id()),
							lifetimes.getOrDefault(frame.id(), Map.of()), keptOfSteps.getOrDefault(frame.id(), Set.of())));
				}
			}
		}

		private Iterator<String> dependenciesOf(String id) {
			return dependencies.getOrDefault(id, Set.of()).iterator();
		}

		/** A step of the search and the steps that its request needs and that the search has not seen yet. */
		private record Frame(String id, Iterator<String> remaining) {

		}

	}

}
