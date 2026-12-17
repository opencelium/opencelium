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
import io.opencelium.common.invoker.Request;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.ResponsePath;
import io.opencelium.execution.path.StepReference;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestItemNames;
import io.opencelium.execution.request.RequestOutcome;

/**
 * Reads the facts of 1 request of the run, which a message about the request can name. It reads names, paths and the
 * host from the invoker and from the public values, and it never reads a protected value, a step value, a header or a
 * body, so a fact holds no value.
 * <p>
 * The items of a request are found as the Request Builder finds the values that it needs: from the placeholders of the
 * request, and from the text of each computed item that a placeholder names. A private item whose text is 1 step
 * reference is a step item, and any other private item is a computed item. The search reads each item once, and it
 * keeps its own stack, so that a long chain of computed items cannot overflow the stack of the thread.
 */
final class RequestFactsReader {

	private static final String PRIVATE = "private";

	private RequestFactsReader() {
	}

	/**
	 * @param planned   the request of the run, with its operation and the paths that the run asked of its response
	 * @param outcome   the outcome of the request; it gives the reason and the status code that select the paths
	 * @param config    the items of the config of the invoker, with the access of each item
	 * @param connector the public values of the connector
	 * @return the facts of the request
	 */
	static RequestFacts of(RunPlan.Planned planned, RequestOutcome outcome, List<ConfigItem> config,
			ConnectorParts connector) {
		Request request = planned.operation().request();
		String host = RequestAddress.of(request.url(), config, connector.publicValues())
			.map(RequestAddress::host)
			.orElse(null);
		return new RequestFacts(host, itemsOf(request, config), pathsOf(planned, outcome));
	}

	/**
	 * The name of each public and protected item that the request names, in the order of first use. A computed item is
	 * read where it is used, so the items of its text come at its place.
	 */
	private static List<String> itemsOf(Request request, List<ConfigItem> config) {
		Map<String, ConfigItem> byName = new HashMap<>();
		config.forEach(item -> byName.putIfAbsent(item.name(), item));
		Set<String> items = new LinkedHashSet<>();
		Set<String> read = new HashSet<>();
		Deque<String> pending = new ArrayDeque<>();
		pushInOrder(RequestItemNames.of(request), pending);
		while (!pending.isEmpty()) {
			String name = pending.pop();
			ConfigItem item = byName.get(name);
			if (item == null || !read.add(name)) {
				continue;
			}
			if (!PRIVATE.equals(item.access())) {
				items.add(name);
			}
			else if (item.value() != null && !(StepReference.read(item.value()) instanceof StepReference.Found)) {
				pushInOrder(RequestItemNames.of(item.value()), pending);
			}
		}
		return List.copyOf(items);
	}

	/** Puts the names on the stack so that the first name comes off first. */
	private static void pushInOrder(Set<String> names, Deque<String> stack) {
		List<String> reversed = new ArrayList<>(names);
		Collections.reverse(reversed);
		reversed.forEach(stack::push);
	}

	/**
	 * The paths that the reason of the request is about: the paths of the step references that the run asked of the
	 * response for no value, and the paths of the error conditions that apply to the status code for an error condition.
	 */
	private static List<String> pathsOf(RunPlan.Planned planned, RequestOutcome outcome) {
		if (outcome.reason() == null) {
			return List.of();
		}
		return switch (outcome.reason()) {
			case NO_VALUE -> planned.valuePaths().stream().map(InvokerPath::text).toList();
			case ERROR_CONDITION -> outcome.statusCode() == null ? List.of()
					: ResponsePath.errorConditionPaths(planned.operation().responses(), outcome.statusCode());
			case PROXY, NO_CONNECTION, TLS, STATUS_CODE, TIMEOUT, TOO_LARGE -> List.of();
		};
	}

}
