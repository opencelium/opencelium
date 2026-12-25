package io.opencelium.execution.engine.shared;

/** The place of a node in the body of a workflow, for the errors of a run. */
public final class NodePath {

	private static final String NODES = "/draft/nodes/";

	private NodePath() {
	}

	/**
	 * @param alias the alias of a node. It has only letters, digits, hyphens and low lines, so it needs no escape.
	 * @return the JSON Pointer (RFC 6901) of the node, for example {@code /draft/nodes/createCI_1}
	 */
	public static String of(String alias) {
		return NODES + alias;
	}

}
