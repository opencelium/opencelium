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
 * The run calls the 2 suppliers again for each request and keeps no copy. {@code proxy} must give a new password array
 * each time, because the request client zeroes it after the send.
 */
public record ConnectorParts(SharedConnector shared, Supplier<Map<String, String>> protectedValues,
		RequestLimits limits, Supplier<Optional<RequestProxy>> proxy) {

	public ConnectorParts(Map<String, String> publicValues, Set<String> acceptedAddresses,
			Supplier<Map<String, String>> protectedValues, RequestLimits limits,
			Supplier<Optional<RequestProxy>> proxy) {
		this(new SharedConnector(List.of(), List.of(), publicValues, acceptedAddresses), protectedValues, limits, proxy);
	}

	ConnectorParts with(List<ConfigItem> config, List<Operation> authentication) {
		return new ConnectorParts(new SharedConnector(config, authentication, publicValues(), acceptedAddresses()),
				protectedValues, limits, proxy);
	}

	public Map<String, String> publicValues() {
		return shared.publicValues();
	}

	public Set<String> acceptedAddresses() {
		return shared.acceptedAddresses();
	}

	/** Without a value of the connector: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "ConnectorParts[shared=" + shared + "]";
	}

}
