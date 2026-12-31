package io.opencelium.execution.engine.flow;

import java.util.Optional;

import io.opencelium.execution.engine.limits.CountedRequest;

public interface ConnectorTurns {

	/// A new request of the connector of the node. Empty for a node without a connector.
	Optional<CountedRequest> nextRequestOf(String alias);

}
