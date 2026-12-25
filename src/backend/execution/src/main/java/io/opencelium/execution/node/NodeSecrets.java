package io.opencelium.execution.node;

import java.util.Map;
import java.util.Optional;

import io.opencelium.execution.request.RequestProxy;

/**
 * Gives the secrets of the connector and of the proxy for 1 execution of a node. The action calls it only for a send, and
 * it keeps nothing of the answers after the request that needs them. A secret global variable is not one of them, because
 * its value is a value of the run.
 */
public interface NodeSecrets {

	/**
	 * The action calls this operation only for an {@code operation} node, and only after the address of each request of
	 * the node is an accepted address of the connector. It calls it again for each request, also for an authentication
	 * step, so that a value that a request does not send does not stay in the memory while it waits for its response.
	 *
	 * @return the text of each protected item of the connector that has a value, by item name
	 */
	Map<String, String> protectedValues();

	/**
	 * The action calls this operation for each request, because the request client zeroes the proxy password after each
	 * send.
	 *
	 * @return the effective proxy of the connector, or the global proxy for a {@code request} node, as a new object for
	 *         each call; empty for a request without a proxy
	 */
	Optional<RequestProxy> proxy();

}
