package io.opencelium.execution.testsupport.fixture;

import java.util.Map;

import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.path.PathLimits;

/** The nodes of a workflow, as the engine gives them to the preparation at the start of a run. */
public final class NodeFixture {

	private NodeFixture() {
	}

	/** @return the node in a run with the default limits */
	public static NodeInput node(String alias, String json) {
		return node(alias, json, RunFixture.DEFAULT_LIMITS);
	}

	/**
	 * @param alias the alias of the node, which also gives its path in the draft of the workflow
	 * @param json  the JSON object of the node, as the workflow holds it
	 */
	@SuppressWarnings("unchecked")
	public static NodeInput node(String alias, String json, PathLimits limits) {
		return new NodeInput(alias, "/draft/nodes/" + alias, (Map<String, ?>) JsonFixture.valueOf(json), limits);
	}

}
