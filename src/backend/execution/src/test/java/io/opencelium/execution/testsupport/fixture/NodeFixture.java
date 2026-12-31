package io.opencelium.execution.testsupport.fixture;

import java.time.Duration;
import java.time.InstantSource;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.execution.authentication.AuthenticationRun;
import io.opencelium.execution.authentication.RequestTurn;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.node.ElementValues;
import io.opencelium.execution.node.FilledNode;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodeConnector;
import io.opencelium.execution.node.NodeFillResult;
import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.node.NodeResult;
import io.opencelium.execution.node.NodeRetry;
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.node.NodeSplit;
import io.opencelium.execution.node.PreparedNode;
import io.opencelium.execution.node.PreparedRequestNode;
import io.opencelium.execution.node.RequestResults;
import io.opencelium.execution.node.RunWait;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.SourceLists;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptRunner;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fake.FakeTurn;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ElementFixture.noElementForm;
import static java.time.ZoneOffset.UTC;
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
		return actionWith(evaluations, CalculationFixture.calculation());
	}

	public static NodeAction actionWith(EvaluationThreads evaluations, InstantSource clock) {
		return actionWith(evaluations, CalculationFixture.calculation(), clock);
	}

	/** @param calculation calculates the expressions of the nodes; it can share its memory with a calculation of the test */
	public static NodeAction actionWith(EvaluationThreads evaluations, Calculation calculation) {
		return actionWith(evaluations, calculation, InstantSource.system());
	}

	private static NodeAction actionWith(EvaluationThreads evaluations, Calculation calculation, InstantSource clock) {
		RequestClient client = new RequestClient(evaluations);
		return new NodeAction(new AuthenticationRun(new RequestBuilder(), client), client, evaluations, calculation, clock);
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
		return new NodeInput(alias, pathOf(alias), fieldsOf(json), limits, CalculationFixture.DEFAULT_LIMITS, Map.of());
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
		return new NodeInput(alias, pathOf(alias), fieldsOf(json), limits, CalculationFixture.DEFAULT_LIMITS, maxPages,
				Map.of(), connector, null);
	}

	/**
	 * @param name      the name of a global variable that is secret in the run
	 * @param addresses each address that can get the secret, as {@code scheme://host:port}
	 * @return the same node in a run that also has this secret global variable
	 */
	public static NodeInput withSecretVariable(NodeInput node, String name, String... addresses) {
		Map<String, Set<String>> secretVariables = new HashMap<>(node.secretVariables());
		secretVariables.put(name, Set.of(addresses));
		return new NodeInput(node.alias(), node.path(), node.node(), node.limits(), node.calculationLimits(),
				node.maxPages(), secretVariables, node.connector(), node.timeLimit(), node.retry(), node.split(),
				node.sourceLists());
	}

	/** @return the same node in a run with these limits for each calculation */
	public static NodeInput withCalculationLimits(NodeInput node, CalculationLimits limits) {
		return new NodeInput(node.alias(), node.path(), node.node(), node.limits(), limits, node.maxPages(),
				node.secretVariables(), node.connector(), node.timeLimit(), node.retry(), node.split(),
				node.sourceLists());
	}

	public static NodeInput withTimeLimit(NodeInput node, int seconds) {
		return new NodeInput(node.alias(), node.path(), node.node(), node.limits(), node.calculationLimits(),
				node.maxPages(), node.secretVariables(), node.connector(), Duration.ofSeconds(seconds), node.retry(),
				node.split(), node.sourceLists());
	}

	public static NodeInput withRetry(NodeInput node, int maxAttempts, int delaySeconds) {
		return withRetry(node, new NodeRetry(maxAttempts, Duration.ofSeconds(delaySeconds)));
	}

	public static NodeInput withRetry(NodeInput node, NodeRetry retry) {
		return new NodeInput(node.alias(), node.path(), node.node(), node.limits(), node.calculationLimits(),
				node.maxPages(), node.secretVariables(), node.connector(), node.timeLimit(), retry, node.split(),
				node.sourceLists());
	}

	public static NodeInput withSplit(NodeInput node, NodeSplit split) {
		return new NodeInput(node.alias(), node.path(), node.node(), node.limits(), node.calculationLimits(),
				node.maxPages(), node.secretVariables(), node.connector(), node.timeLimit(), node.retry(), split,
				node.sourceLists());
	}

	public static NodeInput withOrder(NodeInput node, List<OrderEntry> order) {
		return new NodeInput(node.alias(), node.path(), node.node(), node.limits(), node.calculationLimits(),
				node.maxPages(), node.secretVariables(), node.connector(), node.timeLimit(), node.retry(), node.split(),
				SourceLists.of(order));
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

	/** @return the JSON object of a script without an input, as it gives a value of a node */
	public static String scriptOf(String code) {
		return "{ \"$oc_script\": { \"code\": " + jsonOf(code) + " } }";
	}

	/**
	 * @param inputs the inputs as a JSON object
	 * @return the JSON object of a script, as it gives a value of a node
	 */
	public static String scriptOf(String code, String inputs) {
		return "{ \"$oc_script\": { \"code\": " + jsonOf(code) + ", \"inputs\": " + inputs + " } }";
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

	/**
	 * Prepares the node, which has no error then, and fills it 1 time.
	 *
	 * @param round  the current rounds of the LOOPs around the node; empty for a node outside a LOOP
	 * @param values the values that the node reads
	 */
	public static NodeFillResult fill(NodeAction action, NodeInput node, List<Integer> round, RunValues values) {
		return action.fill(preparedOperation(action, node), round, values, noElementForm(), Optional.empty());
	}

	/**
	 * Prepares the node, which has no error then, and fills it 1 time.
	 *
	 * @param round  the current rounds of the LOOPs around the node; empty for a node outside a LOOP
	 * @param values the values that the node and its scripts read
	 * @param engine runs the scripts of the node
	 */
	public static NodeFillResult fill(NodeAction action, NodeInput node, List<Integer> round, RunValues values,
			RunScriptEngine engine) {
		return action.fill(preparedOperation(action, node), round, values, noElementForm(), scriptsIn(engine));
	}

	public static NodeFillResult fill(NodeAction action, NodeInput node, List<Integer> round, RunValues values,
			ElementValues elements) {
		return action.fill(preparedOperation(action, node), round, values, elements, Optional.empty());
	}

	/** The fields outside the element form read {@code values}. */
	public static NodeFillResult fill(NodeAction action, NodeInput node, List<Integer> round, RunValues values,
			ElementValues elements, RunScriptEngine engine) {
		return action.fill(preparedOperation(action, node), round, values, elements, scriptsIn(engine));
	}

	/** @return the script runner of a run with the default limits of a script and with the time zone UTC */
	public static Optional<ScriptRunner> scriptsIn(RunScriptEngine engine) {
		return Optional.of(new ScriptRunner(engine, new ScriptLimits(5, 128), UTC, new RunStop()));
	}

	/** @return the node outside a LOOP after a preparation and a fill that find no error */
	public static FilledNode filled(NodeAction action, NodeInput node, RunValues values) {
		return switch (fill(action, node, List.of(), values)) {
			case FilledNode filled -> filled;
			case IncorrectNode incorrect -> throw new AssertionError("The node has errors: " + incorrect.errors());
		};
	}

	/** Sends a filled node without a wait for a next try and without a reader of its requests. */
	public static NodeResult send(NodeAction action, FilledNode node, RunKeptValues kept, NodeSecrets secrets,
			RunStop stop) {
		return action.send(node, kept, secrets, stop, _ -> false, new FakeTurn(stop), (_, _, _, _) -> {
		});
	}

	/**
	 * Executes a prepared node that needs no value of the run 1 time. The tests of these nodes send only through this
	 * method, so that a change of the operations of the action changes only this method.
	 *
	 * @param round the current rounds of the LOOPs around the node; empty for a node outside a LOOP
	 * @param kept  the kept values of the run; {@code null} for a {@code request} node
	 */
	public static NodeResult send(NodeAction action, PreparedNode node, List<Integer> round, RunKeptValues kept,
			NodeSecrets secrets) {
		return send(action, node, round, new FakeRunValues(), kept, secrets);
	}

	/**
	 * Fills a prepared node with the values of the run, and sends it when the fill finds no error.
	 *
	 * @param round  the current rounds of the LOOPs around the node; empty for a node outside a LOOP
	 * @param values the values that the node reads
	 * @param kept   the kept values of the run; {@code null} for a {@code request} node
	 */
	public static NodeResult send(NodeAction action, PreparedNode node, List<Integer> round, RunValues values,
			RunKeptValues kept, NodeSecrets secrets) {
		return switch (action.fill(node, round, values, noElementForm(), Optional.empty())) {
			case FilledNode filled -> send(action, filled, kept, secrets, new RunStop());
			case IncorrectNode incorrect -> incorrect;
		};
	}

	/** Prepares, fills and sends the node, whose failed requests can repeat. The preparation finds no error. */
	public static NodeResult sendWithRepeats(NodeAction action, NodeInput node, List<Integer> round, RunValues values,
			RunKeptValues kept, NodeSecrets secrets, RunWait wait) {
		return sendWithRepeats(action, node, round, values, kept, secrets, new RunStop(), wait);
	}

	public static NodeResult sendWithRepeats(NodeAction action, NodeInput node, List<Integer> round, RunValues values,
			RunKeptValues kept, NodeSecrets secrets, RunStop stop, RunWait wait) {
		return switch (fill(action, node, round, values)) {
			case FilledNode filled -> action.send(filled, kept, secrets, stop, wait, new FakeTurn(stop),
					(_, _, _, _) -> {
					});
			case IncorrectNode incorrect -> incorrect;
		};
	}

	public static NodeResult sendWithRepeats(NodeAction action, NodeInput node, RunValues values, RunKeptValues kept,
			NodeSecrets secrets, RunWait wait, RequestResults results) {
		return switch (fill(action, node, List.of(), values)) {
			case FilledNode filled -> {
				RunStop stop = new RunStop();
				yield action.send(filled, kept, secrets, stop, wait, new FakeTurn(stop), results);
			}
			case IncorrectNode incorrect -> incorrect;
		};
	}

	/** Prepares, fills and sends the node, which asks for a turn before each request. */
	public static NodeResult sendWithTurns(NodeAction action, NodeInput node, RunValues values, NodeSecrets secrets,
			RunStop stop, RunWait wait, RequestTurn turn) {
		return action.send(filled(action, node, values), aRun(), secrets, stop, wait, turn, (_, _, _, _) -> {
		});
	}

	public static NodeResult sendElements(NodeAction action, NodeInput node, RunValues values, ElementValues elements,
			RunScriptEngine engine, NodeSecrets secrets, RequestResults results) {
		return switch (fill(action, node, List.of(), values, elements, engine)) {
			case FilledNode filled -> {
				RunStop stop = new RunStop();
				yield action.send(filled, aRun(), secrets, stop, _ -> false, new FakeTurn(stop), results);
			}
			case IncorrectNode incorrect -> throw new AssertionError("The node has errors: " + incorrect.errors());
		};
	}

	/**
	 * Fills a prepared node with the values of the run and with the results of its scripts, and sends it when the fill finds
	 * no error.
	 *
	 * @param round  the current rounds of the LOOPs around the node; empty for a node outside a LOOP
	 * @param values the values that the node and its scripts read
	 * @param engine runs the scripts of the node
	 * @param kept   the kept values of the run; {@code null} for a {@code request} node
	 */
	public static NodeResult send(NodeAction action, PreparedNode node, List<Integer> round, RunValues values,
			RunScriptEngine engine, RunKeptValues kept, NodeSecrets secrets) {
		return switch (action.fill(node, round, values, noElementForm(), scriptsIn(engine))) {
			case FilledNode filled -> send(action, filled, kept, secrets, new RunStop());
			case IncorrectNode incorrect -> incorrect;
		};
	}

	/**
	 * Fills a prepared node outside a LOOP with the values of the run, and sends it until the stop of the run. The fill finds
	 * no error.
	 *
	 * @param values the values that the node reads
	 * @param kept   the kept values of the run; {@code null} for a {@code request} node
	 * @param stop   the stop of the run
	 */
	public static NodeResult sendUntilTheStop(NodeAction action, PreparedNode node, RunValues values, RunKeptValues kept,
			NodeSecrets secrets, RunStop stop) {
		return switch (action.fill(node, List.of(), values, noElementForm(), Optional.empty())) {
			case FilledNode filled -> send(action, filled, kept, secrets, stop);
			case IncorrectNode incorrect -> throw new AssertionError("The node has errors: " + incorrect.errors());
		};
	}

}
