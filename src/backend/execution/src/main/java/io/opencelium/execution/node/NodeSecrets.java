package io.opencelium.execution.node;

import java.util.Map;
import java.util.Optional;

import io.opencelium.execution.request.RequestProxy;

/**
 * No prepared or filled node may hold a protected value or a proxy password. Only this object gives them, for 1
 * request.
 */
public interface NodeSecrets {

	/**
	 * An implementation must make the values again for each call and keep none: a value that a request does not send
	 * must not stay in the memory while this request waits for its response. The action asks only after the address of
	 * each request of the node is an accepted one.
	 */
	Map<String, String> protectedValues();

	/** Must give a new object for each call, because the request client zeroes the proxy password after each send. */
	Optional<RequestProxy> proxy();

}
