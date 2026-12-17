package io.opencelium.execution.authentication;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestProxy;

/**
 * The parts of a connector that the run of the authentication steps of 1 request uses.
 *
 * @param publicValues      the text of each public item of the connector, by item name
 * @param acceptedAddresses the accepted addresses of the connector, each as {@code scheme://host:port}
 * @param protectedValues   gives the text of each protected item of the connector, by item name; the run calls it only
 *                          after the address of each request of the run is an accepted address
 * @param limits            the limits of each request of the run
 * @param proxy             gives the proxy of 1 request, or none; the run calls it for each request, because the
 *                          request client zeroes the proxy password after each send
 */
public record ConnectorParts(Map<String, String> publicValues, Set<String> acceptedAddresses,
		Supplier<Map<String, String>> protectedValues, RequestLimits limits, Supplier<Optional<RequestProxy>> proxy) {

}
