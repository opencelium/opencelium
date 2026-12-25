package io.opencelium.core.workflow;

import java.util.Objects;

/**
 * A reference to a global variable in 1 text of a node of a workflow. Several texts can name 1 global variable, and 1 text
 * can name several ones.
 *
 * @param name  the name of the global variable, which possibly does not exist
 * @param alias the alias of the node
 * @param path  the JSON Pointer (RFC 6901) of the text in the body of the workflow, for example
 *              {@code /draft/nodes/request_1/request/header/X-Team}; the JSON Pointer of the node for a text with a very
 *              long one
 */
public record GlobalVariableReference(String name, String alias, String path) {

	public GlobalVariableReference {
		Objects.requireNonNull(name, "name");
		Objects.requireNonNull(alias, "alias");
		Objects.requireNonNull(path, "path");
	}

}
