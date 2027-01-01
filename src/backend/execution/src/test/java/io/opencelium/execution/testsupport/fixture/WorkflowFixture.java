package io.opencelium.execution.testsupport.fixture;

import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.GlobalVariableData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.common.transport.RunSettings;
import io.opencelium.common.transport.RunStartData;
import io.opencelium.common.workflow.OrderEntry;
import io.opencelium.common.workflow.OrderEntry.If;
import io.opencelium.common.workflow.OrderEntry.Loop;
import io.opencelium.common.workflow.OrderEntry.Parallel;
import io.opencelium.common.workflow.OrderEntry.Script;
import io.opencelium.common.workflow.OrderEntry.Step;

/**
 * The workflow of a run, as its job message holds it. Each entry of the order has a small correct node, until a test gives
 * the node its own JSON object. That object can also be incorrect.
 */
public final class WorkflowFixture {

	private final List<OrderEntry> order;

	private final Map<String, Object> nodes = new LinkedHashMap<>();

	private final Map<String, ConnectorData> connectors = new HashMap<>();

	private final Map<String, Operation> operations = new HashMap<>();

	private final Map<String, GlobalVariableData> globalVariables = new HashMap<>();

	private RunLimits limits = SealedJobMessages.aJobMessage().limits();

	private RunSettings settings = SealedJobMessages.aJobMessage().settings();

	private RunStartData startData;

	private WorkflowFixture(List<OrderEntry> order) {
		this.order = order;
		addSmallNodes(order);
	}

	/** @return a correct workflow without a reference, whose requests have only a method and a URL */
	public static WorkflowFixture withOrder(OrderEntry... order) {
		return new WorkflowFixture(List.of(order));
	}

	/**
	 * A correct workflow with a sequence, an IF and a Parallel. References and expressions are in each part of its requests.
	 * <pre>
	 * getTickets_1
	 * if_1          then: createCI_1    else: skipTicket_1
	 * parallel_1    branch 0: notify_1  branch 1: closeTicket_1
	 * sendReport_1
	 * </pre>
	 */
	public static WorkflowFixture withAnIfAndAParallel() {
		return withOrder(new Step("getTickets_1"),
				new If("if_1", List.of(new Step("createCI_1")), List.of(new Step("skipTicket_1"))),
				new Parallel("parallel_1", List.of(List.of(new Step("notify_1")), List.of(new Step("closeTicket_1")))),
				new Step("sendReport_1"))
			.withNode("if_1", """
					{ "type": "if", "condition": "{#getTickets_1.rs.body.$.state} == 'open'" }""")
			.withNode("createCI_1", """
					{ "type": "request", "method": "POST", "url": "https://cmdb.example.com/objects",
					  "request": { "query": { "team": "{#getTickets_1.rs.body.$.team?}" },
					               "body": { "title": "Ticket {#getTickets_1.rs.body.$.id}" } } }""")
			.withNode("notify_1", """
					{ "type": "request", "method": "POST", "url": "https://chat.example.com/messages",
					  "request": { "body": { "ci": { "$oc_expr": "{#createCI_1.rs.body.$.id} orElse 'none'" } } } }""")
			.withNode("closeTicket_1", """
					{ "type": "request", "method": "POST", "url": "https://tickets.example.com/tickets/:ticketId/close",
					  "request": { "path": { "ticketId": "{#getTickets_1.rs.body.$.id}" },
					               "header": { "X-Team": "{#getTickets_1.rs.body.$.team}" } } }""")
			.withNode("sendReport_1", """
					{ "type": "request", "method": "POST", "url": "https://mail.example.com/reports",
					  "request": { "body": { "status": "{#closeTicket_1.rs.status}" } } }""");
	}

	/**
	 * A correct workflow with a LOOP. The node after it reads the answers of all rounds.
	 * <pre>
	 * getTickets_1
	 * loop_1
	 *   createCI_1
	 * sendReport_1
	 * </pre>
	 */
	public static WorkflowFixture withALoop() {
		return withOrder(new Step("getTickets_1"), new Loop("loop_1", List.of(new Step("createCI_1"))),
				new Step("sendReport_1"))
			.withNode("loop_1", """
					{ "type": "loop", "items": "{#getTickets_1.rs.body.$.result[*]}" }""")
			.withNode("createCI_1", """
					{ "type": "request", "method": "POST", "url": "https://cmdb.example.com/objects",
					  "request": { "body": { "title": "Ticket {#loop_1.item.$.id} of round {#loop_1.index}" } } }""")
			.withNode("sendReport_1", """
					{ "type": "request", "method": "POST", "url": "https://mail.example.com/reports",
					  "request": { "body": { "objects": "{#createCI_1[*].rs.body.$.id}" } } }""");
	}

	/**
	 * @param number the number of the nodes
	 * @return a workflow with only {@code request} nodes, {@code request_0} and so on, each with 1 mistake
	 */
	public static WorkflowFixture withIncorrectRequests(int number) {
		List<String> aliases = IntStream.range(0, number).mapToObj(i -> "request_" + i).toList();
		WorkflowFixture workflow = withOrder(aliases.stream().map(Step::new).toArray(OrderEntry[]::new));
		aliases.forEach(workflow::withAnIncorrectMethod);
		return workflow;
	}

	/**
	 * Replaces a node with a request whose only mistake is its method, {@code TRACE}. A save accepts it, and the engine does
	 * not. The error has the path {@code /draft/nodes/<alias>/method} and the code {@code incorrect-value}.
	 */
	public WorkflowFixture withAnIncorrectMethod(String alias) {
		return withNode(alias, """
				{ "type": "request", "method": "TRACE", "url": "https://tickets.example.com/tickets" }""");
	}

	/**
	 * Replaces a node.
	 *
	 * @param alias an alias that the order names
	 * @param json  the JSON object of the node, as the workflow holds it
	 */
	public WorkflowFixture withNode(String alias, String json) {
		if (nodes.replace(alias, JsonFixture.valueOf(json)) == null) {
			throw new IllegalArgumentException("The order names no node " + alias + ".");
		}
		return this;
	}

	/** Replaces a node with a correct request whose body is the JSON value. */
	public WorkflowFixture withRequestBody(String alias, String body) {
		return withNode(alias, NodeFixture.postWith("\"request\": { \"body\": " + body + " }"));
	}

	/**
	 * Gives the run the data of a connector.
	 *
	 * @param key the connector key, for example {@code tickets} for the nodes of {@link NodeFixture#operationOf(String)}
	 */
	public WorkflowFixture withConnector(String key, ConnectorData connector) {
		connectors.put(key, connector);
		return this;
	}

	/** Gives the run the operation of the invoker that the {@code operation} node with the alias names. */
	public WorkflowFixture withOperation(String alias, Operation operation) {
		operations.put(alias, operation);
		return this;
	}

	/** Gives the run a global variable that is not secret. */
	public WorkflowFixture withVariable(String name, Object value) {
		globalVariables.put(name, new GlobalVariableData(value, null, Set.of()));
		return this;
	}

	/**
	 * Gives the run a secret global variable. Its ciphertext is no correct one, so the run can only examine its workflow.
	 *
	 * @param addresses each address that can get the secret, as {@code scheme://host:port}
	 */
	public WorkflowFixture withSecretVariable(String name, String... addresses) {
		globalVariables.put(name, new GlobalVariableData(null, "no ciphertext", Set.of(addresses)));
		return this;
	}

	/** Gives the run a secret global variable whose ciphertext the run can decrypt. */
	public WorkflowFixture withSecretVariable(String name, GlobalVariableData variable) {
		globalVariables.put(name, variable);
		return this;
	}

	/** Gives the run other limits than the ones of {@link SealedJobMessages#aJobMessage()}. */
	public WorkflowFixture withLimits(RunLimits newLimits) {
		limits = newLimits;
		return this;
	}

	/** Gives the run another time zone than the one of {@link SealedJobMessages#aJobMessage()}. */
	public WorkflowFixture withTimeZone(String timeZone) {
		settings = new RunSettings(timeZone, settings.maxDurationSeconds(), settings.fullLog());
		return this;
	}

	public WorkflowFixture withTheLongestRunTime(Duration time) {
		settings = new RunSettings(settings.timeZone(), time.toSeconds(), settings.fullLog());
		return this;
	}

	/** Gives the run the data of the call of a webhook. Without it, no webhook started the run. */
	public WorkflowFixture withStartData(RunStartData newStartData) {
		startData = newStartData;
		return this;
	}

	/** @return the job message of a run of the workflow, with the other data of {@link SealedJobMessages#aJobMessage()} */
	public JobMessage jobMessage() {
		JobMessage other = SealedJobMessages.aJobMessage();
		return jobMessage(other.run(), other.tenant());
	}

	/** For a test with 2 runs. A run ID has only lower-case letters and digits. */
	public JobMessage jobMessage(String run, TenantId tenant) {
		JobMessage other = SealedJobMessages.aJobMessage();
		return new JobMessage(run, tenant, other.startedBy(), other.startBefore(), nodes, order,
				connectors, operations, globalVariables, null, settings, limits, startData);
	}

	private void addSmallNodes(List<OrderEntry> entries) {
		for (OrderEntry entry : entries) {
			nodes.put(entry.alias(), JsonFixture.valueOf(switch (entry) {
				case Step _ -> NodeFixture.getOf("https://tickets.example.com/tickets");
				case Script _ -> "{ \"type\": \"script\", \"code\": \"return 5;\" }";
				case If _ -> "{ \"type\": \"if\", \"condition\": \"1 == 1\" }";
				case Loop _ -> "{ \"type\": \"loop\", \"items\": \"[1, 2]\" }";
				case Parallel _ -> "{ \"type\": \"parallel\" }";
			}));
			switch (entry) {
				case Step _, Script _ -> {
				}
				case If decision -> {
					addSmallNodes(decision.then());
					addSmallNodes(decision.otherwise());
				}
				case Loop loop -> addSmallNodes(loop.body());
				case Parallel parallel -> parallel.branches().forEach(this::addSmallNodes);
			}
		}
	}

}
