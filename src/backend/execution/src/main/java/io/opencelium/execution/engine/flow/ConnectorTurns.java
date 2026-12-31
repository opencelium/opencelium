package io.opencelium.execution.engine.flow;

import java.util.Optional;

import io.opencelium.execution.engine.limits.CountedRequest;

public interface ConnectorTurns {

	/// The next request of the node, at the end of the sequence of its connector. Empty for a node without a connector.
	Optional<CountedRequest> nextRequestOf(String alias);

}
