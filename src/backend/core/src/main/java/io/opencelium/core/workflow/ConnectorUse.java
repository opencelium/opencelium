package io.opencelium.core.workflow;

import java.util.Objects;

/**
 * The use of a connector by 1 node of a workflow. Several nodes can use 1 connector, and each of them is a use of its
 * own.
 *
 * @param connector the connector key
 * @param alias     the alias of the node
 * @param path      the JSON Pointer (RFC 6901) of the connector key in the body of the workflow, for example
 *                  {@code /draft/nodes/createCI_1/connector}
 */
public record ConnectorUse(String connector, String alias, String path) {

	public ConnectorUse {
		Objects.requireNonNull(connector, "connector");
		Objects.requireNonNull(alias, "alias");
		Objects.requireNonNull(path, "path");
	}

}
