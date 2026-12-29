package io.opencelium.execution.authentication;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.path.ResponsePath;
import io.opencelium.execution.path.StepReference;
import io.opencelium.execution.request.RequestItemNames;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.SharedConnector;

public final class RequestFactsReader {

	private static final String PRIVATE = "private";

	private RequestFactsReader() {
	}

	static RequestFacts of(Operation operation, List<InvokerPath> valuePaths, RequestOutcome outcome,
			SharedConnector connector, String host) {
		Used used = usedBy(RequestItemNames.of(operation.request()), connector);
		return new RequestFacts(host, used.items(), pathsOf(operation, valuePaths, outcome, used));
	}

	public static List<String> itemsOf(Set<String> names, SharedConnector connector) {
		return usedBy(names, connector).items();
	}

	private static Used usedBy(Set<String> names, SharedConnector connector) {
		Set<String> items = new LinkedHashSet<>();
		Set<String> stepPaths = new LinkedHashSet<>();
		Set<String> read = new HashSet<>();
		// No recursion: a long sequence of computed items would overflow the stack of the thread.
		Deque<String> pending = new ArrayDeque<>();
		pushInOrder(names, pending);
		while (!pending.isEmpty()) {
			String name = pending.pop();
			ConfigItem item = connector.item(name);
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

	private static void pushInOrder(Set<String> names, Deque<String> stack) {
		List<String> reversed = new ArrayList<>(names);
		Collections.reverse(reversed);
		reversed.forEach(stack::push);
	}

	private static List<String> pathsOf(Operation operation, List<InvokerPath> valuePaths, RequestOutcome outcome,
			Used used) {
		return switch (outcome.reason()) {
			case NO_VALUE -> valuePaths.stream().map(InvokerPath::text).toList();
			case ERROR_CONDITION -> outcome.statusCode() == null ? List.of()
					: ResponsePath.errorConditionPaths(operation.responses(), outcome.statusCode());
			case INCORRECT_VALUE -> used.stepPaths();
			case PROXY, NO_CONNECTION, TLS, STATUS_CODE, TIMEOUT, TOO_LARGE -> List.of();
		};
	}

	private record Used(List<String> items, List<String> stepPaths) {

		/**
		 * Without the paths: a filter in a path can hold a credential, and a log line can show the text of a record.
		 */
		@Override
		public String toString() {
			return "Used[items=" + items + ", stepPaths=" + stepPaths.size() + "]";
		}

	}

}
