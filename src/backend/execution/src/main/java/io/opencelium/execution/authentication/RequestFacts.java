package io.opencelium.execution.authentication;

import java.util.List;

/**
 * A message shows these parts. So they must hold no value of an item or of a response, and {@code host} must come from
 * the public values alone.
 */
public record RequestFacts(String host, List<String> items, List<String> paths) {

	public RequestFacts {
		items = List.copyOf(items);
		paths = List.copyOf(paths);
	}

	public static final RequestFacts NONE = new RequestFacts(null, List.of(), List.of());

	/**
	 * Without the host, which can be the name of an internal system, and without the paths, because a filter in a path
	 * can hold a credential: a log line can show the text of a record.
	 */
	@Override
	public String toString() {
		return "RequestFacts[items=" + items + ", paths=" + paths.size() + "]";
	}

}
