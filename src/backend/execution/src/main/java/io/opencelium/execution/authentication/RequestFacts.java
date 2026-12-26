package io.opencelium.execution.authentication;

import java.util.List;

/**
 * The parts of 1 failed request of the run of the authentication steps that the message about the request can name. They
 * come from the invoker and from the request URL: names, paths and a host. They hold no value, no header and no body. A
 * successful request and a kept step have no message, so they have {@link #NONE}.
 *
 * @param host  the host of the request URL from the public values alone, never from a protected value; {@code null}
 *              when no host is known
 * @param items the name of each public and protected item that the request names, directly or through a computed item,
 *              each name 1 time, in the order of first use; no step item and no other private item
 * @param paths for the reason {@code NO_VALUE}, the path of each step reference that the run asked of the response of
 *              the step; for the reason {@code ERROR_CONDITION}, the path of each error condition of the response of
 *              the request that applies to the status code; for the reason {@code INCORRECT_VALUE}, the path of each
 *              step reference that the request uses, directly or through a computed item; empty for each other
 *              request. Each path is its text in the invoker, for example {@code body.$.error}
 */
public record RequestFacts(String host, List<String> items, List<String> paths) {

	/** Copies the lists, so that the facts do not change after the constructor. */
	public RequestFacts {
		items = List.copyOf(items);
		paths = List.copyOf(paths);
	}

	/** No facts: no host, no item and no path. */
	public static final RequestFacts NONE = new RequestFacts(null, List.of(), List.of());

	/**
	 * Without the host and with only the number of the paths: the host can be the name of an internal system, and a path
	 * can hold a credential in a filter.
	 */
	@Override
	public String toString() {
		return "RequestFacts[items=" + items + ", paths=" + paths.size() + "]";
	}

}
