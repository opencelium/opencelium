package io.opencelium.execution.engine.shared;

public final class NodePath {

	private static final String NODES = "/draft/nodes/";

	private NodePath() {
	}

	public static String of(String alias) {
		return NODES + alias;
	}

}
