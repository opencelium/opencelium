package io.opencelium.execution.node;

import java.util.List;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.SharedConnector;

/**
 * {@code shared} must be 1 object for all nodes of a run with the connector, because an invoker can have very many
 * items. The size limit in {@code limits} is only for an authentication step: the response to the node has the limit of
 * the run.
 */
public record NodeConnector(SharedConnector shared, Operation operation, RequestLimits limits) {

	public NodeConnector(List<ConfigItem> config, List<Operation> authentication, Operation operation,
			Map<String, String> publicValues, Set<String> acceptedAddresses, RequestLimits limits) {
		this(new SharedConnector(config, authentication, publicValues, acceptedAddresses), operation, limits);
	}

	public List<ConfigItem> config() {
		return shared.config();
	}

	public List<Operation> authentication() {
		return shared.authentication();
	}

	public Map<String, String> publicValues() {
		return shared.publicValues();
	}

	public Set<String> acceptedAddresses() {
		return shared.acceptedAddresses();
	}

	/** Without the operation, which can hold a credential of the invoker: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "NodeConnector[shared=" + shared + "]";
	}

}
