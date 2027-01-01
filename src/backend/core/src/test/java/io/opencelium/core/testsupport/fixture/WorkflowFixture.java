package io.opencelium.core.testsupport.fixture;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The bodies of a workflow for a test: a workflow with each node type except a script, a workflow with a raw request at
 * each place of an order, a workflow with 3 raw requests in sequence, a workflow with an IF and a Parallel, 2 workflows
 * with a LOOP, a workflow with each setting, a workflow without a request, and a workflow with the nodes that a test
 * gives. A body is a JSON tree, so that a test adds, changes or removes a part before it sends the body with
 * {@code toString()}.
 */
public final class WorkflowFixture {

	/** Keeps each digit of a number, so that a test can give a number that core refuses. */
	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.build();

	private static final String EACH_NODE_TYPE = """
			{
			  "name": "Sync tickets to CMDB",
			  "description": "Makes a CI for each open ticket.",
			  "draft": {
			    "nodes": {
			      "getTickets_1": {
			        "type": "operation", "name": "Get tickets", "connector": "6f1c2a", "operation": "getTickets",
			        "method": "GET", "url": "{url}/tickets",
			        "request": { "query": { "state": "new" }, "header": { "Authorization": "{token}" } }
			      },
			      "loop_1": { "type": "loop", "items": "{#getTickets_1.rs.body.$.result[*]}", "concurrency": 10 },
			      "if_1": { "type": "if", "condition": "{#loop_1.item.$.state} == 'open'" },
			      "createCI_1": {
			        "type": "operation", "connector": "8b20d4", "operation": "createConfigItem",
			        "method": "POST", "url": "{url}/objects",
			        "request": {
			          "body": {
			            "Title": "Ticket {#loop_1.item.$.id}",
			            "Email": { "$oc_expr": "{#loop_1.item.$.email} orElse 'none'" }
			          }
			        }
			      },
			      "parallel_1": { "type": "parallel" },
			      "updateTicket_1": {
			        "type": "operation", "name": "Close ticket", "connector": "6f1c2a", "operation": "updateTicket",
			        "method": "POST", "url": "{url}/tickets/:ticketId/close",
			        "request": { "path": { "ticketId": "{#loop_1.item.$.id}" }, "header": { "Authorization": "{token}" },
			          "body": { "CI": "{#createCI_1.rs.body.$.id}" } }
			      },
			      "request_1": {
			        "type": "request", "method": "POST", "url": "https://chat.example.com/channels/:channel",
			        "request": { "path": { "channel": "support" }, "body": { "text": "CI {#createCI_1.rs.body.$.id}" } }
			      }
			    },
			    "order": [
			      { "alias": "getTickets_1" },
			      { "alias": "loop_1", "body": [
			        { "alias": "if_1",
			          "then": [
			            { "alias": "createCI_1" },
			            { "alias": "parallel_1",
			              "branches": [ [ { "alias": "updateTicket_1" } ], [ { "alias": "request_1" } ] ] }
			          ],
			          "else": [] }
			      ] }
			    ],
			    "layout": { "getTickets_1": { "x": 80, "y": 120 } }
			  }
			}
			""";

	private static final String EACH_BLOCK = """
			{
			  "name": "Sync tickets",
			  "draft": {
			    "nodes": {
			      "getTickets_1": { "type": "request", "method": "GET", "url": "https://api.example.com/tickets",
			        "request": { "query": { "state": "new" } } },
			      "loop_1": { "type": "loop", "items": "{#getTickets_1.rs.body.$.result[*]}" },
			      "if_1": { "type": "if", "condition": "{#loop_1.item.$.state} == 'open'" },
			      "createCI_1": { "type": "request", "method": "POST", "url": "https://api.example.com/objects" },
			      "skipTicket_1": { "type": "request", "method": "POST", "url": "https://api.example.com/skipped" },
			      "parallel_1": { "type": "parallel" },
			      "notify_1": { "type": "request", "method": "POST", "url": "https://chat.example.com/messages",
			        "request": { "body": { "text": "CI {#createCI_1.rs.body.$.id}" } } },
			      "closeTicket_1": { "type": "request", "method": "POST", "url": "https://api.example.com/closed" },
			      "sendReport_1": { "type": "request", "method": "POST", "url": "https://mail.example.com/reports" }
			    },
			    "order": [
			      { "alias": "getTickets_1" },
			      { "alias": "loop_1", "body": [
			        { "alias": "if_1", "then": [ { "alias": "createCI_1" } ], "else": [ { "alias": "skipTicket_1" } ] },
			        { "alias": "parallel_1", "branches": [ [ { "alias": "notify_1" } ], [ { "alias": "closeTicket_1" } ] ] }
			      ] },
			      { "alias": "sendReport_1" }
			    ]
			  }
			}
			""";

	private static final String SEQUENCE = """
			{
			  "name": "Sync tickets",
			  "draft": {
			    "nodes": {
			      "getTickets_1": { "type": "request", "method": "GET", "url": "https://api.example.com/tickets" },
			      "createCI_1": { "type": "request", "method": "POST", "url": "https://api.example.com/objects",
			        "request": { "body": { "ticket": "{#getTickets_1.rs.body.$.id}",
			                               "title": "Ticket {#getTickets_1.rs.body.$.title}" } } },
			      "notify_1": { "type": "request", "method": "POST", "url": "https://api.example.com/messages",
			        "request": { "body": { "text": "CI {#createCI_1.rs.body.$.id}" } } }
			    },
			    "order": [ { "alias": "getTickets_1" }, { "alias": "createCI_1" }, { "alias": "notify_1" } ]
			  }
			}
			""";

	private static final String AN_IF_AND_A_PARALLEL = """
			{
			  "name": "Sync tickets",
			  "draft": {
			    "nodes": {
			      "getTickets_1": { "type": "request", "method": "GET", "url": "https://api.example.com/tickets" },
			      "if_1": { "type": "if", "condition": "{#getTickets_1.rs.body.$.state} == 'open'" },
			      "createCI_1": { "type": "request", "method": "POST", "url": "https://api.example.com/objects",
			        "request": { "body": { "ticket": "{#getTickets_1.rs.body.$.id}" } } },
			      "skipTicket_1": { "type": "request", "method": "POST", "url": "https://api.example.com/skipped",
			        "request": { "body": { "ticket": "{#getTickets_1.rs.body.$.id}" } } },
			      "parallel_1": { "type": "parallel" },
			      "notify_1": { "type": "request", "method": "POST", "url": "https://api.example.com/messages" },
			      "archive_1": { "type": "request", "method": "POST", "url": "https://api.example.com/archive" },
			      "closeTicket_1": { "type": "request", "method": "POST", "url": "https://api.example.com/closed" },
			      "sendReport_1": { "type": "request", "method": "POST", "url": "https://api.example.com/reports",
			        "request": { "body": {
			          "result": { "$oc_expr": "{#createCI_1.rs.body.$.id} orElse {#skipTicket_1.rs.body.$.id}" },
			          "message": "{#notify_1.rs.body.$.id}",
			          "closed": "{#closeTicket_1.rs.body.$.id}" } } }
			    },
			    "order": [
			      { "alias": "getTickets_1" },
			      { "alias": "if_1", "then": [ { "alias": "createCI_1" } ], "else": [ { "alias": "skipTicket_1" } ] },
			      { "alias": "parallel_1",
			        "branches": [ [ { "alias": "notify_1" }, { "alias": "archive_1" } ], [ { "alias": "closeTicket_1" } ] ] },
			      { "alias": "sendReport_1" }
			    ]
			  }
			}
			""";

	private static final String A_LOOP = """
			{
			  "name": "Sync tickets",
			  "draft": {
			    "nodes": {
			      "getTickets_1": { "type": "request", "method": "GET", "url": "https://api.example.com/tickets" },
			      "loop_1": { "type": "loop", "items": "{#getTickets_1.rs.body.$.result[*]}" },
			      "createCI_1": { "type": "request", "method": "POST", "url": "https://api.example.com/objects/:ticket",
			        "request": { "path": { "ticket": "{#loop_1.item.$.id}" },
			                     "body": { "title": "{#loop_1.item.$.title}", "round": "{#loop_1.index}" } } },
			      "notify_1": { "type": "request", "method": "POST", "url": "https://api.example.com/messages",
			        "request": { "body": { "ticket": "{#loop_1.item.$.id}" } } },
			      "sendReport_1": { "type": "request", "method": "POST", "url": "https://api.example.com/reports",
			        "request": { "body": { "cis": "{#createCI_1[*].rs.body.$.id}" } } }
			    },
			    "order": [
			      { "alias": "getTickets_1" },
			      { "alias": "loop_1", "body": [ { "alias": "createCI_1" }, { "alias": "notify_1" } ] },
			      { "alias": "sendReport_1" }
			    ]
			  }
			}
			""";

	private static final String A_LOOP_IN_A_LOOP = """
			{
			  "name": "Sync ports",
			  "draft": {
			    "nodes": {
			      "getCIs_1": { "type": "request", "method": "GET", "url": "https://api.example.com/cis" },
			      "loop_1": { "type": "loop", "items": "{#getCIs_1.rs.body.$.result[*]}" },
			      "loop_2": { "type": "loop", "items": "{#loop_1.item.$.ports}" },
			      "createPort_1": { "type": "request", "method": "POST", "url": "https://api.example.com/ports",
			        "request": { "body": { "ci": "{#loop_1.item.$.name}", "port": "{#loop_2.item.$}" } } }
			    },
			    "order": [
			      { "alias": "getCIs_1" },
			      { "alias": "loop_1", "body": [ { "alias": "loop_2", "body": [ { "alias": "createPort_1" } ] } ] }
			    ]
			  }
			}
			""";

	private static final String EACH_SETTING = """
			{
			  "timeZone": "Europe/Berlin",
			  "maxDurationSeconds": 600,
			  "secondStart": "parallel",
			  "fullLog": { "enabled": true, "keepSuccessful": 4, "keepFailed": 5 }
			}
			""";

	private static final String FILL = "FILL";

	private WorkflowFixture() {
	}

	/**
	 * A correct workflow with each node type except a script, in a nested order, and with references, placeholders, an
	 * expression and a layout.
	 */
	public static ObjectNode withEachNodeType() {
		return (ObjectNode) JSON.readTree(EACH_NODE_TYPE);
	}

	/**
	 * The workflow of {@link #withEachNodeType()} with a connector that exists in each connector-operation node.
	 *
	 * @param connectorKey the key of a connector that the sender of the workflow can use
	 */
	public static ObjectNode withEachNodeType(String connectorKey) {
		ObjectNode workflow = withEachNodeType();
		for (JsonNode node : workflow.at("/draft/nodes")) {
			if (node.has("connector")) {
				((ObjectNode) node).put("connector", connectorKey);
			}
		}
		return workflow;
	}

	/**
	 * The workflow of {@link #withEachNodeType()} with 2 connectors that exist. The node {@code getTickets_1} at the top
	 * level and the node {@code updateTicket_1} in a branch of the Parallel have the first one, and the node
	 * {@code createCI_1} in {@code then} of the IF has the second one.
	 *
	 * @param ticketConnectorKey the key of a connector that the sender of the workflow can use
	 * @param objectConnectorKey the key of another connector that the sender of the workflow can use
	 */
	public static ObjectNode withEachNodeType(String ticketConnectorKey, String objectConnectorKey) {
		ObjectNode workflow = withEachNodeType(ticketConnectorKey);
		((ObjectNode) workflow.at("/draft/nodes/createCI_1")).put("connector", objectConnectorKey);
		return workflow;
	}

	/**
	 * A correct workflow with a raw request at each place of an order: {@code getTickets_1} before the LOOP
	 * {@code loop_1}, {@code createCI_1} in {@code then} and {@code skipTicket_1} in {@code else} of an IF in the LOOP,
	 * {@code notify_1} and {@code closeTicket_1} in the 2 branches of a Parallel in the LOOP, and {@code sendReport_1}
	 * after the LOOP.
	 */
	public static ObjectNode withEachBlock() {
		return (ObjectNode) JSON.readTree(EACH_BLOCK);
	}

	/**
	 * A correct workflow with 3 raw requests in sequence, and without a block. {@code getTickets_1} gets {@code /tickets}.
	 * {@code createCI_1} posts to {@code /objects} a body with the {@code id} and the {@code title} of the ticket.
	 * {@code notify_1} posts to {@code /messages} a body with the {@code id} of the object.
	 */
	public static ObjectNode withASequence() {
		return (ObjectNode) JSON.readTree(SEQUENCE);
	}

	/**
	 * The sequence of {@link #withASequence()} with {@code GET /cis} as its second node, which a later process sends again.
	 * The body of the last node has the title from the first node and the ID from the second one.
	 */
	public static ObjectNode withAGetAsTheSecondNode() {
		ObjectNode workflow = withASequence();
		workflow.withObject("/draft/nodes/createCI_1")
			.put("method", "GET")
			.put("url", "https://api.example.com/cis")
			.remove("request");
		setRequestBody(workflow, "notify_1",
				"{ \"text\": \"{#getTickets_1.rs.body.$.title} {#createCI_1.rs.body.$.id}\" }");
		return workflow;
	}

	/**
	 * A correct workflow with raw requests in sequence, in an IF and in a Parallel, and without a LOOP:
	 * <pre>
	 * getTickets_1    GET /tickets
	 * if_1            the ticket has the state open
	 *   then: createCI_1      POST /objects, with the id of the ticket
	 *   else: skipTicket_1    POST /skipped, with the id of the ticket
	 * parallel_1
	 *   branch 0: notify_1        POST /messages
	 *             archive_1       POST /archive
	 *   branch 1: closeTicket_1   POST /closed
	 * sendReport_1    POST /reports, with the id of the response in then or in else, and of a response in each branch
	 * </pre>
	 */
	public static ObjectNode withAnIfAndAParallel() {
		return (ObjectNode) JSON.readTree(AN_IF_AND_A_PARALLEL);
	}

	/** {@code notify_1} reads no response of {@code createCI_1}, so it has no missing value after a failure with continue. */
	public static ObjectNode withALoop() {
		return (ObjectNode) JSON.readTree(A_LOOP);
	}

	public static ObjectNode withALoopInALoop() {
		return (ObjectNode) JSON.readTree(A_LOOP_IN_A_LOOP);
	}

	/**
	 * A correct workflow with 1 raw request, the node {@code request_1}, and with each setting. No setting has its default,
	 * so that a default does not look like the value of the workflow. The exception is the time zone: its default is the
	 * time zone of the tenant or of the host, which can also be {@code Europe/Berlin}.
	 */
	public static ObjectNode withEachSetting() {
		return withSettings(EACH_SETTING);
	}

	/**
	 * A correct workflow with 1 raw request, the node {@code request_1}, and with the settings.
	 *
	 * @param settings the JSON text of the field {@code settings}, which can break each rule of the settings
	 */
	public static ObjectNode withSettings(String settings) {
		ObjectNode workflow = withNode("request_1", """
				{ "type": "request", "method": "GET", "url": "https://api.example.com/tickets" }
				""");
		workflow.set("settings", JSON.readTree(settings));
		return workflow;
	}

	/**
	 * A correct workflow with 1 node, the IF {@code if_1} without a node in its branches. A run of it is completed without a
	 * request.
	 */
	public static ObjectNode withoutARequest() {
		return withNode("if_1", "{ \"type\": \"if\", \"condition\": \"1 == 1\" }");
	}

	/**
	 * Gives a raw request or a connector operation of a workflow a request with only the body.
	 *
	 * @param body the body as JSON text, for example a text in quotes
	 */
	public static void setRequestBody(ObjectNode workflow, String alias, String body) {
		((ObjectNode) workflow.at("/draft/nodes/" + alias)).putObject("request").set("body", JSON.readTree(body));
	}

	/**
	 * The JSON text of a correct workflow with the node {@code request_1}, a raw request with the body.
	 *
	 * @param body the JSON text of the body of the request, which is in the workflow with exactly these characters
	 */
	public static String withRequestBody(String body) {
		return withRequestBody("Sync tickets", body);
	}

	/** The workflow of {@link #withRequestBody(String)} with another workflow name: an owner has each name only 1 time. */
	public static String withRequestBody(String name, String body) {
		return withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://api.example.com/tickets",
				  "request": { "body": "FILL" } }
				""").put("name", name).toString().replace("\"" + FILL + "\"", body);
	}

	/** A workflow with 1 node, as {@link #withNodes} makes it. */
	public static ObjectNode withNode(String alias, String node) {
		return withNodes(Map.of(alias, node));
	}

	/**
	 * A workflow with a name, the nodes, and an order that names each node 1 time at the top level, with the lists
	 * that the type of the node has in the order. The lists hold no node.
	 *
	 * @param nodes the JSON text of each node, by alias; it can break each rule of a node
	 */
	public static ObjectNode withNodes(Map<String, String> nodes) {
		ObjectNode workflow = JSON.createObjectNode();
		workflow.put("name", "Sync tickets");
		ObjectNode draft = workflow.putObject("draft");
		ObjectNode byAlias = draft.putObject("nodes");
		ArrayNode order = draft.putArray("order");
		nodes.forEach((alias, text) -> {
			JsonNode node = JSON.readTree(text);
			byAlias.set(alias, node);
			ObjectNode entry = order.addObject().put("alias", alias);
			switch (node.path("type").asString("")) {
				case "if" -> {
					entry.putArray("then");
					entry.putArray("else");
				}
				case "loop" -> entry.putArray("body");
				case "parallel" -> {
					ArrayNode branches = entry.putArray("branches");
					branches.addArray();
					branches.addArray();
				}
				default -> {
				}
			}
		});
		return workflow;
	}

	/** A correct workflow whose JSON text has exactly the number of bytes: a long text in the body of 1 request. */
	public static byte[] ofSize(int bytes) {
		String workflow = withNode("request_1", """
				{ "type": "request", "method": "POST", "url": "https://chat.example.com/messages",
				  "request": { "body": { "text": "FILL" } } }
				""").toString();
		int fill = bytes - (workflow.length() - FILL.length());
		return workflow.replace(FILL, "x".repeat(fill)).getBytes(StandardCharsets.UTF_8);
	}

}
