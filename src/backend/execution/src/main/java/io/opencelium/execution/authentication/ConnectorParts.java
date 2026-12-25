package io.opencelium.execution.authentication;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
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
 * @param protectedValues   gives the text of each protected item of the connector, by item name; the run calls it for
 *                          each request, at the build of that request, and only after the address of each request of
 *                          the run is an accepted address. The run keeps no copy of what it gives.
 * @param limits            the limits of each request of the run
 * @param proxy             gives the proxy of 1 request, or none; the run calls it for each request, because the
 *                          request client zeroes the proxy password after each send
 */
public record ConnectorParts(Map<String, String> publicValues, Set<String> acceptedAddresses,
		Supplier<Map<String, String>> protectedValues, RequestLimits limits, Supplier<Optional<RequestProxy>> proxy) {

	/** Copies the public values and the accepted addresses, so that the object does not change after its constructor. */
	public ConnectorParts {
		// Not Map.copyOf and Set.copyOf: an OpenCelium user can choose many names and addresses with 1 hash code, and only a
		// HashMap and a HashSet stay fast then.
		publicValues = Collections.unmodifiableMap(new HashMap<>(publicValues));
		acceptedAddresses = Collections.unmodifiableSet(new HashSet<>(acceptedAddresses));
	}

	/** Only the numbers of the public values and of the accepted addresses: a log line shows a record. */
	@Override
	public String toString() {
		return "ConnectorParts[publicValues=" + publicValues.size() + ", acceptedAddresses="
				+ acceptedAddresses.size() + "]";
	}

}
