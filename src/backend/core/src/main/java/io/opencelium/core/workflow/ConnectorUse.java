package io.opencelium.core.workflow;

import java.util.Objects;

/**
 * {@code operation} is {@code null} when the node names no operation of the invoker, and the invoker possibly does not
 * have the operation that the node names.
 */
public record ConnectorUse(String connector, String alias, String path, String operation) {

	public ConnectorUse {
		Objects.requireNonNull(connector, "connector");
		Objects.requireNonNull(alias, "alias");
		Objects.requireNonNull(path, "path");
	}

}
