package io.opencelium.execution.authentication;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.ResponsePath;
import io.opencelium.execution.path.StepReference;
import io.opencelium.execution.request.RequestItemNames;
import io.opencelium.execution.request.RequestOutcome;

/**
 * Reads the facts of 1 request of the run, which a message about the request can name. It reads names and paths from the
 * invoker, and it never reads a value of the connector, a step value, a header or a body, so a fact holds no value.
 * <p>
 * The items of a request are found as the Request Builder finds the values that it needs: from the placeholders of the
 * request, and from the text of each computed item that a placeholder names. A private item whose text is 1 step
 * reference is a step item, and any other private item is a computed item. The search reads each item once, and it
 * keeps its own stack, so that a long chain of computed items cannot overflow the stack of the thread.
 */
public final class RequestFactsReader {

	private static final String PRIVATE = "private";

	private RequestFactsReader() {
	}

	/**
	 * @param operation  the authentication step or the operation, with its request and its responses
	 * @param valuePaths the paths that the run asked of the response
	 * @param outcome    the outcome of the request; it gives the reason and the status code that select the paths
	 * @param config     the items of the config of the invoker, with the access of each item
	 * @param host       the host of the request from the public values alone; {@code null} when no host is known
	 * @return the facts of the request
	 */
	static RequestFacts of(Operation operation, List<InvokerPath> valuePaths, RequestOutcome outcome,
			List<ConfigItem> config, String host) {
		Used used = usedBy(RequestItemNames.of(operation.request()), config);
		return new RequestFacts(host, used.items(), pathsOf(operation, valuePaths, outcome, used));
	}

	/**
	 * A computed item is read where it is used, so the items of its text come at its place.
	 *
	 * @param names  the name of each item that a request names, in the order of first use
	 * @param config the items of the config of the invoker, with the access of each item
	 * @return the name of each public and protected item that the request needs, in the order of first use
	 */
	public static List<String> itemsOf(Set<String> names, List<ConfigItem> config) {
		return usedBy(names, config).items();
	}

	/** Reads each item that the names need 1 time: the items and the step references, each in the order of first use. */
	private static Used usedBy(Set<String> names, List<ConfigItem> config) {
		Map<String, ConfigItem> byName = new HashMap<>();
		config.forEach(item -> byName.putIfAbsent(item.name(), item));
		Set<String> items = new LinkedHashSet<>();
		Set<String> stepPaths = new LinkedHashSet<>();
		Set<String> read = new HashSet<>();
		Deque<String> pending = new ArrayDeque<>();
		pushInOrder(names, pending);
		while (!pending.isEmpty()) {
			String name = pending.pop();
			ConfigItem item = byName.get(name);
			if (item == null || !read.add(name)) {
				continue;
			}
			if (!PRIVATE.equals(item.access())) {
				items.add(name);
			}
			else if (item.value() != null) {
				if (StepReference.read(item.value()) instanceof StepReference.Found found) {
					stepPaths.add(found.reference().path().text());
				}
				else {
					pushInOrder(RequestItemNames.of(item.value()), pending);
				}
			}
		}
		return new Used(List.copyOf(items), List.copyOf(stepPaths));
	}

	/** Puts the names on the stack so that the first name comes off first. */
	private static void pushInOrder(Set<String> names, Deque<String> stack) {
		List<String> reversed = new ArrayList<>(names);
		Collections.reverse(reversed);
		reversed.forEach(stack::push);
	}

	/**
	 * The paths that the reason of the request is about: the paths of the step references that the run asked of the
	 * response for no value, the paths of the error conditions that apply to the status code for an error condition, and
	 * the paths of the step references that the request uses for an incorrect value.
	 */
	private static List<String> pathsOf(Operation operation, List<InvokerPath> valuePaths, RequestOutcome outcome,
			Used used) {
		if (outcome.reason() == null) {
			return List.of();
		}
		return switch (outcome.reason()) {
			case NO_VALUE -> valuePaths.stream().map(InvokerPath::text).toList();
			case ERROR_CONDITION -> outcome.statusCode() == null ? List.of()
					: ResponsePath.errorConditionPaths(operation.responses(), outcome.statusCode());
			case INCORRECT_VALUE -> used.stepPaths();
			case PROXY, NO_CONNECTION, TLS, STATUS_CODE, TIMEOUT, TOO_LARGE -> List.of();
		};
	}

	/**
	 * What a request takes its values from.
	 *
	 * @param items     the name of each public and protected item
	 * @param stepPaths the path of each step reference
	 */
	private record Used(List<String> items, List<String> stepPaths) {

		/** With only the number of the paths: a path can hold a credential in a filter. */
		@Override
		public String toString() {
			return "Used[items=" + items + ", stepPaths=" + stepPaths.size() + "]";
		}

	}

}
