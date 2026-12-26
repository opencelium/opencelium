package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.SharedConnector;

/**
 * The data of the connector of 1 {@code operation} node that are the same for each execution of the node in a run. They
 * hold no secret: {@link NodeSecrets} gives the protected values and the proxy for a send. The text of the record shows no
 * value.
 *
 * @param shared    the items, the authentication steps, the public values and the accepted addresses: 1 object for all
 *                  nodes with this connector, because an invoker can have very many items
 * @param operation the operation of the invoker that the node names, for its error conditions and its pagination;
 *                  {@code null} when the node names none, and when the invoker does not have it
 * @param limits    the limits of the connector: the time limit and the TLS certificate check of each request, and the
 *                  largest response body of an authentication step. The response to the request of the node has the size
 *                  limit of the run.
 */
public record NodeConnector(SharedConnector shared, Operation operation, RequestLimits limits) {

	/** The connector of a node that shares it with no other node. The first 5 parameters are the parts of the 2 components. */
	public NodeConnector(List<ConfigItem> config, List<Operation> authentication, Operation operation,
			Map<String, String> publicValues, Set<String> acceptedAddresses, RequestLimits limits) {
		this(new SharedConnector(config, authentication, publicValues, acceptedAddresses), operation, limits);
	}

	/** @return the items of the config of the invoker */
	public List<ConfigItem> config() {
		return shared.config();
	}

	/** @return the authentication steps of the invoker, in the order of the invoker */
	public List<Operation> authentication() {
		return shared.authentication();
	}

	/** @return the text of each public item that has a value, by item name */
	public Map<String, String> publicValues() {
		return shared.publicValues();
	}

	/** @return the accepted addresses of the connector, each as {@code scheme://host:port} */
	public Set<String> acceptedAddresses() {
		return shared.acceptedAddresses();
	}

	/** Without the operation: a log line shows a record, and an operation of an invoker can have a credential. */
	@Override
	public String toString() {
		return "NodeConnector[shared=" + shared + "]";
	}

}
