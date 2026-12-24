package io.opencelium.execution.testsupport.fixture;

import java.util.Map;

import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.node.PreparedNode;
import io.opencelium.execution.path.PathLimits;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;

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

	/**
	 * @param fields the other fields of the node, as JSON
	 * @return the JSON object of a {@code request} node with the method {@code POST} and a correct URL
	 */
	public static String postWith(String fields) {
		return "{ \"type\": \"request\", \"method\": \"POST\", \"url\": \"https://tickets.example.com/tickets\", "
				+ fields + " }";
	}

	/** @return the JSON object of a {@code request} node with only the method {@code GET} and the URL */
	public static String getOf(String url) {
		return "{ \"type\": \"request\", \"method\": \"GET\", \"url\": " + jsonOf(url) + " }";
	}

	/** @return the node after a preparation that finds no error */
	public static PreparedNode prepared(NodeAction action, NodeInput node) {
		return switch (action.prepare(node)) {
			case PreparedNode prepared -> prepared;
			case IncorrectNode incorrect -> throw new AssertionError("The node has errors: " + incorrect.errors());
		};
	}

}
