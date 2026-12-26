package io.opencelium.execution.authentication;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.request.SharedConnector;

/**
 * The parts of a connector that the run of the authentication steps of 1 request uses.
 *
 * @param shared          the items and the authentication steps of the invoker, the text of each public item, and the
 *                        accepted addresses. All runs of 1 connector can have the same object.
 * @param protectedValues gives the text of each protected item of the connector, by item name; the run calls it for
 *                        each request, at the build of that request, and only after the address of each request of
 *                        the run is an accepted address. The run keeps no copy of what it gives.
 * @param limits          the limits of each request of the run
 * @param proxy           gives the proxy of 1 request, or none; the run calls it for each request, because the
 *                        request client zeroes the proxy password after each send
 */
public record ConnectorParts(SharedConnector shared, Supplier<Map<String, String>> protectedValues,
		RequestLimits limits, Supplier<Optional<RequestProxy>> proxy) {

	/**
	 * The parts without the invoker, for a run that gets the items and the authentication steps of the invoker as lists. The
	 * object has a copy of the values and of the addresses. The other parameters are the ones of the record.
	 *
	 * @param publicValues      the text of each public item of the connector, by item name
	 * @param acceptedAddresses the accepted addresses of the connector, each as {@code scheme://host:port}
	 */
	public ConnectorParts(Map<String, String> publicValues, Set<String> acceptedAddresses,
			Supplier<Map<String, String>> protectedValues, RequestLimits limits,
			Supplier<Optional<RequestProxy>> proxy) {
		this(new SharedConnector(List.of(), List.of(), publicValues, acceptedAddresses), protectedValues, limits, proxy);
	}

	/**
	 * @param config         the items of the config of the invoker
	 * @param authentication the authentication steps of the invoker, in the order of the invoker
	 * @return the same parts with this invoker
	 */
	ConnectorParts with(List<ConfigItem> config, List<Operation> authentication) {
		return new ConnectorParts(new SharedConnector(config, authentication, publicValues(), acceptedAddresses()),
				protectedValues, limits, proxy);
	}

	/** @return the text of each public item of the connector, by item name */
	public Map<String, String> publicValues() {
		return shared.publicValues();
	}

	/** @return the accepted addresses of the connector, each as {@code scheme://host:port} */
	public Set<String> acceptedAddresses() {
		return shared.acceptedAddresses();
	}

	/** Only the numbers of the shared parts: a log line shows a record. */
	@Override
	public String toString() {
		return "ConnectorParts[shared=" + shared + "]";
	}

}
