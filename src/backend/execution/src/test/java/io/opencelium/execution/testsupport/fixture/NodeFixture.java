package io.opencelium.execution.testsupport.fixture;

import java.time.InstantSource;
import java.util.Map;

import io.opencelium.execution.authentication.AuthenticationRun;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodeConnector;
import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.node.PreparedNode;
import io.opencelium.execution.node.PreparedRequestNode;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

/** The nodes of a workflow, as the engine gives them to the preparation at the start of a run, and their action. */
public final class NodeFixture {

	/** The default of the installation setting with the limit of the pages. */
	public static final int DEFAULT_MAX_PAGES = 10_000;

	private NodeFixture() {
	}

	/**
	 * Makes the action for each test, so that a change of its collaborators changes only this method.
	 *
	 * @param evaluations evaluate the paths of the invoker in a response
	 */
	public static NodeAction actionWith(EvaluationThreads evaluations) {
		RequestClient client = new RequestClient(evaluations);
		return new NodeAction(new AuthenticationRun(new RequestBuilder(), client), client, evaluations);
	}

	/** @return the kept values of the connector in a new run; the nodes that get the same object are in the same run */
	public static RunKeptValues aRun() {
		return new RunKeptValues(InstantSource.system());
	}

	/** @return the {@code request} node in a run with the default limits */
	public static NodeInput node(String alias, String json) {
		return node(alias, json, RunFixture.DEFAULT_LIMITS);
	}

	/**
	 * @param alias the alias of the node, which also gives its path in the draft of the workflow
	 * @param json  the JSON object of the node, as the workflow holds it
	 */
	public static NodeInput node(String alias, String json, PathLimits limits) {
		return new NodeInput(alias, pathOf(alias), fieldsOf(json), limits);
	}

	/** @return the {@code operation} node in a run with the default limits */
	public static NodeInput node(String alias, String json, NodeConnector connector) {
		return node(alias, json, RunFixture.DEFAULT_LIMITS, connector);
	}

	/**
	 * @param alias the alias of the node, which also gives its path in the draft of the workflow
	 * @param json  the JSON object of the node, as the workflow holds it
	 */
	public static NodeInput node(String alias, String json, PathLimits limits, NodeConnector connector) {
		return node(alias, json, limits, DEFAULT_MAX_PAGES, connector);
	}

	/**
	 * @param alias    the alias of the node, which also gives its path in the draft of the workflow
	 * @param json     the JSON object of the node, as the workflow holds it
	 * @param maxPages the limit of the run for the pages of 1 list
	 */
	public static NodeInput node(String alias, String json, PathLimits limits, int maxPages, NodeConnector connector) {
		return new NodeInput(alias, pathOf(alias), fieldsOf(json), limits, maxPages, connector);
	}

	private static String pathOf(String alias) {
		return "/draft/nodes/" + alias;
	}

	@SuppressWarnings("unchecked")
	private static Map<String, ?> fieldsOf(String json) {
		return (Map<String, ?>) JsonFixture.valueOf(json);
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

	/** @return the JSON object of an {@code operation} node with the method {@code GET}, the URL and no request value */
	public static String operationOf(String url) {
		return operationOf("GET", url, "\"request\": {}");
	}

	/**
	 * @param fields the other fields of the node, as JSON
	 * @return the JSON object of an {@code operation} node that names the operation {@code getPrivate}
	 */
	public static String operationOf(String method, String url, String fields) {
		return "{ \"type\": \"operation\", \"connector\": \"tickets\", \"operation\": \"getPrivate\", \"method\": "
				+ jsonOf(method) + ", \"url\": " + jsonOf(url) + ", " + fields + " }";
	}

	/** @return the {@code request} node after a preparation that finds no error */
	public static PreparedRequestNode prepared(NodeAction action, NodeInput node) {
		return assertInstanceOf(PreparedRequestNode.class, preparedOperation(action, node));
	}

	/** @return the {@code operation} node after a preparation that finds no error */
	public static PreparedNode preparedOperation(NodeAction action, NodeInput node) {
		return switch (action.prepare(node)) {
			case PreparedNode prepared -> prepared;
			case IncorrectNode incorrect -> throw new AssertionError("The node has errors: " + incorrect.errors());
		};
	}

}
