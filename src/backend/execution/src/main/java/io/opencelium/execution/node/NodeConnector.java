package io.opencelium.execution.node;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.request.RequestLimits;

/**
 * The data of the connector of 1 {@code operation} node that are the same for each execution of the node in a run. They
 * hold no secret: {@link NodeSecrets} gives the protected values and the proxy for a send. The text of the record shows
 * no value.
 *
 * @param config            the items of the config of the invoker, with the access of each item and the text of each
 *                          private item
 * @param authentication    the authentication steps of the invoker, in the order of the invoker
 * @param operation         the operation of the invoker that the node names, for its error conditions and its pagination;
 *                          {@code null} when the node names none, and when the invoker does not have it
 * @param publicValues      the text of each public item that has a value, by item name
 * @param acceptedAddresses the accepted addresses of the connector, each as {@code scheme://host:port}
 * @param limits            the limits of the connector: the time limit and the TLS certificate check of each request, and
 *                          the largest response body of an authentication step. The response to the request of the node
 *                          has the size limit of the run.
 */
public record NodeConnector(List<ConfigItem> config, List<Operation> authentication, Operation operation,
		Map<String, String> publicValues, Set<String> acceptedAddresses, RequestLimits limits) {

	/** Copies the lists, the values and the addresses, so that the object does not change after its constructor. */
	public NodeConnector {
		config = List.copyOf(config);
		authentication = List.copyOf(authentication);
		// Not Map.copyOf and Set.copyOf: an OpenCelium user can choose many names and addresses with 1 hash code, and only a
		// HashMap and a HashSet stay fast then.
		publicValues = Collections.unmodifiableMap(new HashMap<>(publicValues));
		acceptedAddresses = Collections.unmodifiableSet(new HashSet<>(acceptedAddresses));
	}

	/**
	 * Only the names of the public items and the numbers of the other parts: a log line shows a record, and the text of a
	 * private item, an authentication step or a public value can hold a credential.
	 */
	@Override
	public String toString() {
		return "NodeConnector[config=" + config.size() + ", authentication=" + authentication.size() + ", publicValues="
				+ publicValues.keySet() + ", acceptedAddresses=" + acceptedAddresses.size() + "]";
	}

}
