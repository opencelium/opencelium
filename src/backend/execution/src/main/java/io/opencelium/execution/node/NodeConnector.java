package io.opencelium.execution.node;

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
 * @param operation         the operation of the invoker that the node names, for its error conditions; {@code null} when
 *                          the node names none, and when the invoker does not have it
 * @param publicValues      the text of each public item that has a value, by item name
 * @param acceptedAddresses the accepted addresses of the connector, each as {@code scheme://host:port}
 * @param limits            the limits of the connector: the time limit and the TLS certificate check of each request, and
 *                          the largest response body of an authentication step. The response to the request of the node
 *                          has the size limit of the run.
 */
public record NodeConnector(List<ConfigItem> config, List<Operation> authentication, Operation operation,
		Map<String, String> publicValues, Set<String> acceptedAddresses, RequestLimits limits) {

}
