package io.opencelium.common.transport;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import com.fasterxml.jackson.core.JsonPointer;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.ErrorCondition;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.invoker.Pagination;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.RefusalRule;
import io.opencelium.common.invoker.Request;
import io.opencelium.common.invoker.Response;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.workflow.OrderEntry;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The form of a job message has 2 parts:
 * <ul>
 * <li>The start of the bytes: the format number and the run ID in readable form, in each format. A reader finds them also
 * in a format that it does not know, and it never gives a part of a run ID or a text that is no run ID.</li>
 * <li>The data: 1 JSON text. A reader gives the same data that the writer got, with each digit of each number and with
 * the order of the keys. It refuses a text with a field that the form does not have, and a text without a field that
 * the form has. The entry of a script has only the alias, the same as the entry of a node that sends a request, and the
 * type of the node tells the reader which of the 2 it is.</li>
 * </ul>
 */
class JobMessageFormTest {

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

	/** The form does not examine a ciphertext. */
	private static final String ITEM_CIPHERTEXT = "aXRlbS1jaXBoZXJ0ZXh0";

	private static final String PROXY_CIPHERTEXT = "cHJveHktY2lwaGVydGV4dA==";

	private static final String VARIABLE_CIPHERTEXT = "dmFyaWFibGUtY2lwaGVydGV4dA==";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	/** Texts with each kind of character that JSON changes, and each JSON type at more than 1 depth. */
	private static final String NODES = """
			{
			  "getTickets_1": {
			    "type": "operation", "connector": "6f1c2a", "operation": "getTickets", "method": "GET",
			    "url": "{url}/tickets", "request": { "query": { "state": "new" }, "header": { "Authorization": "{token}" } }
			  },
			  "loop_1": { "type": "loop", "items": "{#getTickets_1.rs.body.$.result[*]}", "concurrency": 10 },
			  "if_1": { "type": "if", "condition": "{#loop_1.item.$.state} == 'open'" },
			  "createCI_1": {
			    "type": "request", "method": "POST", "url": "https://cmdb.example.com/objects",
			    "request": {
			      "body": {
			        "Title": "Größe \\"7\\" \\\\ 日本 🚀\\n\\t\\u0001 </script>", "": "empty key", "a.b": [ [], {}, [ null, true, false ] ],
			        "Email": { "$oc_expr": "{#loop_1.item.$.email} orElse 'none'" }, "Empty": ""
			      }
			    }
			  },
			  "parallel_1": { "type": "parallel" },
			  "notify_1": { "type": "request", "method": "GET", "url": "https://chat.example.com" }
			}
			""";

	/** Each kind of entry, also with lists that hold nothing. */
	private static final List<OrderEntry> ORDER = List.of(new OrderEntry.Step("getTickets_1"),
			new OrderEntry.Loop("loop_1",
					List.of(new OrderEntry.If("if_1", List.of(new OrderEntry.Step("createCI_1")), List.of()),
							new OrderEntry.Parallel("parallel_1",
									List.of(List.of(new OrderEntry.Step("notify_1")), List.of())))),
			new OrderEntry.If("if_2", List.of(), List.of()), new OrderEntry.Loop("loop_2", List.of()),
			new OrderEntry.Parallel("parallel_2", List.of(List.of(), List.of())));

	private static final String NODES_WITH_SCRIPTS = """
			{
			  "script_1": { "type": "script", "inputs": { "limit": "{#global.limit}" }, "code": "return { a: '\\\\n{#' };\\n" },
			  "getTickets_1": { "type": "request", "method": "GET", "url": "https://desk.example.com/tickets" },
			  "loop_1": { "type": "loop", "items": "{#getTickets_1.rs.body.$.result[*]}" },
			  "if_1": { "type": "if", "condition": "{#script_1.result.$.a} == 'open'" },
			  "script_2": { "type": "script", "code": "return 2;" },
			  "createCI_1": { "type": "request", "method": "POST", "url": "https://cmdb.example.com/objects" },
			  "script_3": { "type": "script", "code": "return 3;" },
			  "parallel_1": { "type": "parallel" },
			  "script_4": { "type": "script", "code": "return 4;" },
			  "notify_1": { "type": "request", "method": "GET", "url": "https://chat.example.com" },
			  "script_5": { "type": "script", "code": "return 5;" }
			}
			""";

	/** The order of {@link #NODES_WITH_SCRIPTS}, with a script in each kind of list. */
	private static final List<OrderEntry> ORDER_WITH_SCRIPTS = List.of(new OrderEntry.Script("script_1"),
			new OrderEntry.Step("getTickets_1"),
			new OrderEntry.Loop("loop_1", List.of(
					new OrderEntry.If("if_1", List.of(new OrderEntry.Script("script_2"), new OrderEntry.Step("createCI_1")),
							List.of(new OrderEntry.Script("script_3"))),
					new OrderEntry.Parallel("parallel_1",
							List.of(List.of(new OrderEntry.Script("script_4")), List.of(new OrderEntry.Step("notify_1")))),
					new OrderEntry.Script("script_5"))));

	/**
	 * An authentication step with a default value of each type: a decimal, a whole number, a boolean and a text. The model
	 * holds each number as a decimal. The 4 operations here are possible in an invoker, and each part of the model has a
	 * value in at least 1 of them.
	 */
	private static final Operation LOGIN = new Operation("login", "Get a token", null,
			new Request("POST", "{url}/oauth/token", null, List.of(new Header("X-Client", true, "{apiKey}")),
					new Body("application/json", "object", false, List.of(aField("weight", "number", new BigDecimal("1.5")),
							aField("force", "boolean", true), aField("grant", "string", "{username}"),
							new Field("scope", null, "array", null, true, false,
									List.of(new Field(null, 0, "integer", null, false, null, null, null,
											new BigDecimal("3600"))),
									new Items("integer", "int64", false, null, null), null)), null)),
			null, List.of(new Response("2XX", List.of(new Header("X-Session", null, null)), null,
					List.of(new ErrorCondition("body.$.error", true, null, null)))));

	/** The body of the response is an array of arrays of objects. */
	private static final Operation SEARCH = new Operation("searchIssues", "Search issues", "Gives a list.",
			new Request("GET", "{url}/search",
					List.of(new Parameter("startAt", "query", "integer", "int32", false, null, null, null,
							new BigDecimal("3600")),
							new Parameter("ids", "query", "array", null, null, "form", true,
									new Items("string", null, null, null, null), null)),
					null, null),
			new Pagination("offset", "startAt", null, null, null, "body.$.issues", "body.$.total", null),
			List.of(new Response("200", null, new Body("application/json", "array", null, null,
					new Items("array", null, null, null,
							new Items("object", null, true,
									List.of(new Field("id", null, "integer", "int64", null, true, null, null, null)),
									null))),
					List.of(new ErrorCondition("body.$.state", null, "failed", null),
							new ErrorCondition(null, null, null, "expired")))));

	/** 1 pagination has only 1 target, so each target has its own operation. */
	private static final Operation LIST_WITH_A_HEADER = new Operation("listDocuments", "List documents", null,
			new Request("GET", "{url}/documents", null, List.of(new Header("X-Next", null, null)), null),
			new Pagination("cursor", null, "X-Next", null, "header.$.X-Next", "body.$.items", null, "body.$.more"),
			List.of(new Response("200", null, null, null)));

	private static final Operation LIST_WITH_A_FIELD = new Operation("listUsers", "List users", null,
			new Request("POST", "{url}/graphql", null, null,
					new Body("application/json", null, true, List.of(aField("query", "string", "query { users { id } }"),
							new Field("variables", null, "object", null, null, null,
									List.of(aField("after", "string", null)), null, null)), null)),
			new Pagination("cursor", null, null, "variables.after", "body.$.next", "body.$.users", null, null),
			List.of(new Response("200", null, null, null)));

	/** The objects of the 2 parts whose keys are data. Each other object of the 2 parts has exactly its fields. */
	private static final Set<String> KEYED_BY_DATA = Set.of("connectors", "operations", "publicValues", "secrets");

	@Test
	void readGivesTheSameJobMessageWhenWriteMadeTheText() throws IOException {
		JobMessage message = aJobMessage(nodes(NODES));

		assertEquals(Optional.of(message), read(textOf(message)));
	}

	/** Each list also has an entry of a node that sends a request, before or after the script. */
	@Test
	void readGivesTheSameJobMessageWhenAScriptIsInEachListOfTheOrder() throws IOException {
		JobMessage message = aJobMessage(nodes(NODES_WITH_SCRIPTS), ORDER_WITH_SCRIPTS);

		assertEquals(Optional.of(message), read(textOf(message)));
	}

	/** The connectors have a proxy with a proxy username and a proxy password, a proxy without them, and no proxy. */
	@Test
	void readGivesTheSameConnectorsAndOperationsWhenWriteMadeTheText() throws IOException {
		JobMessage message = aJobMessageWithConnectors();

		assertEquals(Optional.of(message), read(textOf(message)));
	}

	@Test
	void readGivesTheSameGlobalVariablesAndTheSameGlobalProxyWhenWriteMadeTheText() throws IOException {
		JobMessage message = aJobMessageWithGlobalVariables();

		assertEquals(Optional.of(message), read(textOf(message)));
	}

	@Test
	void readGivesTheSameStartDataWhenWriteMadeTheText() throws IOException {
		JobMessage message = aJobMessageWithStartData();

		assertEquals(Optional.of(message), read(textOf(message)));
	}

	@Test
	void writeGivesTheQueryTheHeadersAndTheBodyWhenTheJobMessageHasStartData() throws IOException {
		JsonNode json = JSON.readTree(textOf(aJobMessageWithStartData()));

		assertEquals(JSON.readTree("""
				{
				  "query": { "host": [ "srv1" ], "tag": [ "a", "b" ], "empty": [ "" ] },
				  "headers": { "X-Event": [ "ticket-created" ], "Accept": [ "text/html", "application/json" ] },
				  "body": "{ \\"title\\": \\"Größe 日本 🚀 \\\\n </script>\\" }\\r\\n\\u0001"
				}
				"""), json.path("startData"));
	}

	/** A part without a value is {@code null} in the text, as the global proxy. */
	@Test
	void writeGivesNullForTheStartDataWhenNoWebhookStartedTheRun() throws IOException {
		JobMessage message = aJobMessage(nodes(NODES));

		JsonNode json = JSON.readTree(textOf(message));

		assertTrue(json.path("startData").isNull(), "the field startData: " + json.path("startData").getNodeType());
	}

	@Test
	void writeGivesOnlyTheAliasWhenTheEntryIsTheOneOfAScript() throws IOException {
		JsonNode json = JSON.readTree(textOf(aJobMessage(nodes(NODES_WITH_SCRIPTS), ORDER_WITH_SCRIPTS)));

		assertEquals(JSON.readTree("""
				[
				  { "alias": "script_1" },
				  { "alias": "getTickets_1" },
				  { "alias": "loop_1", "body": [
				    { "alias": "if_1",
				      "then": [ { "alias": "script_2" }, { "alias": "createCI_1" } ], "else": [ { "alias": "script_3" } ] },
				    { "alias": "parallel_1", "branches": [ [ { "alias": "script_4" } ], [ { "alias": "notify_1" } ] ] },
				    { "alias": "script_5" }
				  ] }
				]
				"""), json.at("/workflow/order"));
	}

	/** Each entry has only its alias, and only the first node is a script. One node is a text, and none has the last alias. */
	@Test
	void readGivesTheEntryOfAScriptOnlyWhenTheNodeWithTheAliasIsAScript() throws IOException {
		Map<String, Object> nodes = nodes("""
				{
				  "script_1": { "type": "script", "code": "return 5;" },
				  "script_2": { "type": "request", "code": "return 5;" },
				  "script_3": { "type": "Script" }, "script_4": { "type": 5 }, "script_5": {},
				  "script_6": { "inputs": { "type": "script" } }, "script_7": "script"
				}
				""");
		List<String> aliases = List.of("script_1", "script_2", "script_3", "script_4", "script_5", "script_6", "script_7",
				"script_9");
		List<OrderEntry> steps = aliases.stream().map(alias -> (OrderEntry) new OrderEntry.Step(alias)).toList();

		JobMessage read = read(textOf(aJobMessage(nodes, steps))).orElseThrow();

		assertEquals(List.of(new OrderEntry.Script("script_1"), new OrderEntry.Step("script_2"),
				new OrderEntry.Step("script_3"), new OrderEntry.Step("script_4"), new OrderEntry.Step("script_5"),
				new OrderEntry.Step("script_6"), new OrderEntry.Step("script_7"), new OrderEntry.Step("script_9")),
				read.order());
	}

	/** An equal map can have another order of the keys, and an external system can need the order of its body. */
	@Test
	void readKeepsTheOrderOfTheKeysWhenAnObjectHasSeveralKeys() throws IOException {
		String node = """
				{
				  "zebra_1": { "url": "u", "type": "request", "body": { "z": 1, "a": 2, "m": 3, "b": 4 } },
				  "alpha_1": {}, "mango_1": {}, "delta_1": {}, "yak_1": {}, "bravo_1": {}, "kilo_1": {}, "echo_1": {}
				}
				""";

		JobMessage read = read(textOf(aJobMessage(nodes(node)))).orElseThrow();

		assertEquals(List.of("zebra_1", "alpha_1", "mango_1", "delta_1", "yak_1", "bravo_1", "kilo_1", "echo_1"),
				new ArrayList<>(read.nodes().keySet()));
		Map<?, ?> zebra = (Map<?, ?>) read.nodes().get("zebra_1");
		assertEquals(List.of("url", "type", "body"), new ArrayList<>(zebra.keySet()));
		assertEquals(List.of("z", "a", "m", "b"), new ArrayList<>(((Map<?, ?>) zebra.get("body")).keySet()));
	}

	/** 2 decimals are equal only with the same digits and the same exponent. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("numbersOfEachType")
	void readKeepsEachDigitWhenANodeHoldsTheNumber(Number number) throws IOException {
		JobMessage message = aJobMessage(Map.of("request_1", Map.of("body", List.of(number))));

		JobMessage read = read(textOf(message)).orElseThrow();

		List<?> body = (List<?>) ((Map<?, ?>) read.nodes().get("request_1")).get("body");
		assertEquals(new BigDecimal(number.toString()), new BigDecimal(body.getFirst().toString()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("numbersOfEachType")
	void readKeepsEachDigitWhenTheValueOfAGlobalVariableIsTheNumber(Number number) throws IOException {
		JobMessage message = aJobMessageWith(Map.of("limit", aGlobalVariable(number)), null);

		JobMessage read = read(textOf(message)).orElseThrow();

		assertEquals(Set.of("limit"), read.globalVariables().keySet());
		assertEquals(new BigDecimal(number.toString()),
				new BigDecimal(read.globalVariables().get("limit").value().toString()));
	}

	/**
	 * The number types of a stored node and of a global variable: a decimal has 34 digits or less, and it can be a large
	 * whole number.
	 */
	static Stream<Number> numbersOfEachType() {
		return Stream.of(0, -7, Integer.MAX_VALUE, Long.MIN_VALUE, new BigDecimal("0.10"), new BigDecimal("-0.5"),
				new BigDecimal("1234567890123456789012345678.901234"),
				new BigDecimal("1234567890123456789012345678901234"), new BigDecimal("1E+3"),
				new BigDecimal("-1.50E-30"), new BigDecimal("1E+6000"));
	}

	@Test
	void writeGivesTheFieldsOfTheFormWhenTheJobMessageHasEachPart() throws IOException {
		JsonNode json = JSON
			.readTree(textOf(aJobMessage(new RunLimits(20, 5, 1000, 500, 6, 10_000, 5, 128, 24, 3))));

		assertEquals(RUN, json.path("run").asText());
		assertEquals("acme", json.path("tenant").asText());
		assertEquals("user", json.path("startedBy").asText());
		assertEquals("2030-01-02T03:00:00Z", json.path("startBefore").asText());
		assertEquals(JSON.readTree(NODES), json.at("/workflow/nodes"));
		assertEquals(JSON.readTree("""
				[
				  { "alias": "getTickets_1" },
				  { "alias": "loop_1", "body": [
				    { "alias": "if_1", "then": [ { "alias": "createCI_1" } ], "else": [] },
				    { "alias": "parallel_1", "branches": [ [ { "alias": "notify_1" } ], [] ] }
				  ] },
				  { "alias": "if_2", "then": [], "else": [] },
				  { "alias": "loop_2", "body": [] },
				  { "alias": "parallel_2", "branches": [ [], [] ] }
				]
				"""), json.at("/workflow/order"));
		assertEquals(JSON.readTree("""
				{ "timeZone": "Europe/Berlin", "maxDurationSeconds": 86400, "fullLog": false }
				"""), json.path("settings"));
		assertEquals(JSON.readTree("""
				{
				  "max-response-size-mb": 20, "max-path-seconds": 5, "max-path-memory-mb": 1000,
				  "max-expression-memory-mb": 500, "max-expression-seconds": 6, "max-pages": 10000,
				  "max-script-seconds": 5, "max-script-memory-mb": 128, "max-downtime-hours": 24, "max-crashes": 3
				}
				"""), json.path("limits"));
	}

	/** Each limit has its own number, so the test finds a limit in the field of another one. */
	@Test
	void writeAndReadKeepEachLimitInItsOwnFieldWhenAllLimitsAreDifferent() throws IOException {
		JobMessage message = aJobMessage(new RunLimits(1, 2, 3, 4, 5, 6, 7, 8, 9, 10));

		byte[] json = textOf(message);

		assertEquals(JSON.readTree("""
				{
				  "max-response-size-mb": 1, "max-path-seconds": 2, "max-path-memory-mb": 3,
				  "max-expression-memory-mb": 4, "max-expression-seconds": 5, "max-pages": 6,
				  "max-script-seconds": 7, "max-script-memory-mb": 8, "max-downtime-hours": 9, "max-crashes": 10
				}
				"""), JSON.readTree(json).path("limits"));
		assertEquals(Optional.of(message), read(json));
	}

	/** The first read shows that only the new field refuses the text. */
	@ParameterizedTest(name = "in {0}")
	@ValueSource(strings = { "", "/workflow", "/workflow/order/0", "/workflow/order/1/body/0", "/settings", "/limits" })
	void readGivesNothingWhenAnObjectOfTheFormHasAnUnknownField(String object) throws IOException {
		JobMessage message = aJobMessage(nodes(NODES));
		JsonNode json = JSON.readTree(textOf(message));
		assertEquals(Optional.of(message), read(JSON.writeValueAsBytes(json)));

		((ObjectNode) json.at(object)).put("unknown", 1);

		assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(json)));
	}

	/** The first read shows that only the missing field refuses the text. */
	@ParameterizedTest(name = "without {0}")
	@ValueSource(strings = { "/run", "/tenant", "/startedBy", "/startBefore", "/workflow", "/workflow/nodes",
			"/workflow/order", "/workflow/order/0/alias", "/connectors", "/operations", "/globalVariables", "/globalProxy",
			"/startData", "/settings", "/settings/timeZone", "/settings/maxDurationSeconds", "/settings/fullLog",
			"/limits",
			"/limits/max-response-size-mb", "/limits/max-path-seconds", "/limits/max-path-memory-mb",
			"/limits/max-expression-memory-mb", "/limits/max-expression-seconds", "/limits/max-pages",
			"/limits/max-script-seconds", "/limits/max-script-memory-mb", "/limits/max-downtime-hours",
			"/limits/max-crashes" })
	void readGivesNothingWhenAFieldOfTheFormIsMissing(String field) throws IOException {
		JobMessage message = aJobMessage(nodes(NODES));
		JsonNode json = JSON.readTree(textOf(message));
		assertEquals(Optional.of(message), read(JSON.writeValueAsBytes(json)));

		JsonPointer pointer = JsonPointer.compile(field);
		JsonNode removed = ((ObjectNode) json.at(pointer.head())).remove(pointer.last().getMatchingProperty());

		assertNotNull(removed, field);
		assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(json)));
	}

	@Test
	void readGivesNothingWhenAPartOrTheFullTextIsNull() throws IOException {
		assertEquals(Optional.empty(), read("null".getBytes(StandardCharsets.UTF_8)));
		for (String part : List.of("run", "workflow", "connectors", "operations", "limits")) {
			ObjectNode json = (ObjectNode) JSON.readTree(textOf(aJobMessageWithConnectors()));
			json.putNull(part);
			assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(json)), part);
		}
	}

	/** The keys of the connectors and of the operations do not count, so the size is not above the one of the full text. */
	@Test
	void sizeOfCountsTheTextsOfTheConnectorAndOfTheOperationsWhenBothHaveALongText() throws IOException {
		ConnectorData connector = new ConnectorData(List.of(), List.of(), Map.of("text", "x".repeat(20_000)), Set.of(), 30,
				true, null, null, List.of(), Map.of());
		Operation operation = new Operation("list", null, null, null, null,
				List.of(new Response("200", null, null, List.of(new ErrorCondition(null, null, null, "y".repeat(30_000))))));
		int fullText = textOf(aJobMessage(Map.of(), List.of(), Map.of("6f1c2a", connector), Map.of("list_1", operation))).length;

		long size = JobMessageForm.sizeOf(connector, List.of(operation));

		assertTrue(size > 50_000 && size <= fullText, size + " of " + fullText);
	}

	@Test
	void readGivesNothingWhenATextOfAConnectorIsANumberOrABoolean() throws IOException {
		ObjectNode json = (ObjectNode) JSON.readTree(textOf(aJobMessageWithConnectors()));
		ObjectNode proxy = (ObjectNode) json.at("/connectors/6f1c2a/proxy");

		proxy.put("url", 5);
		assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(json)), "a number");
		proxy.put("url", 1.5);
		assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(json)), "a decimal");
		proxy.put("url", true);
		assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(json)), "a boolean");
	}

	/** Without the refusal, the engine would send a request without a credential. */
	@Test
	void readGivesNothingWhenTheSecretsOfAConnectorAreNull() throws IOException {
		ObjectNode json = (ObjectNode) JSON.readTree(textOf(aJobMessageWithConnectors()));

		((ObjectNode) json.at("/connectors/6f1c2a")).putNull("secrets");

		assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(json)));
	}

	/** A part without a value is {@code null} in the text, so an object has the same fields in each job message. */
	@Test
	void readGivesNothingWhenAnObjectOfAConnectorOrOfAnOperationHasAnotherFieldOrOneFieldLess() throws IOException {
		JobMessage message = aJobMessageWithConnectors();
		ObjectNode json = (ObjectNode) JSON.readTree(textOf(message));
		assertEquals(Optional.of(message), read(JSON.writeValueAsBytes(json)));

		for (JsonPointer object : objectsOfTheConnectorsAndTheOperations(json)) {
			assertRefusedWithAnotherFieldOrOneFieldLess(json, object);
		}
	}

	/** Without the refusal, the engine would send a request without a credential, or not through the proxy. */
	@Test
	void readGivesNothingWhenAGlobalVariableOrTheGlobalProxyHasAnotherFieldOrOneFieldLess() throws IOException {
		JobMessage message = aJobMessageWithGlobalVariables();
		ObjectNode json = (ObjectNode) JSON.readTree(textOf(message));
		assertEquals(Optional.of(message), read(JSON.writeValueAsBytes(json)));

		for (String object : List.of("/globalVariables/limits", "/globalVariables/chatToken", "/globalProxy")) {
			assertRefusedWithAnotherFieldOrOneFieldLess(json, JsonPointer.compile(object));
		}
		json.putNull("globalVariables");
		assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(json)), "without the global variables");
	}

	/** Without the refusal, a node would read a missing value in place of an error of the job message. */
	@Test
	void readGivesNothingWhenTheStartDataHasAnotherFieldOneFieldLessOrAFieldThatIsNull() throws IOException {
		JobMessage message = aJobMessageWithStartData();
		ObjectNode json = (ObjectNode) JSON.readTree(textOf(message));
		assertEquals(Optional.of(message), read(JSON.writeValueAsBytes(json)));

		assertRefusedWithAnotherFieldOrOneFieldLess(json, JsonPointer.compile("/startData"));
		for (String field : List.of("query", "headers", "body")) {
			ObjectNode changed = json.deepCopy();
			((ObjectNode) changed.path("startData")).putNull(field);
			assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(changed)), field + " is null");
		}
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "null", "{}", "[]", "1", "no JSON" })
	void readGivesNothingWhenTheTextIsNoJobMessage(String text) throws IOException {
		assertEquals(Optional.empty(), read(text.getBytes(StandardCharsets.UTF_8)));
	}

	@Test
	void readGivesNothingWhenTheTextIsCutOrHasASecondValue() throws IOException {
		byte[] text = textOf(aJobMessage(nodes(NODES)));

		assertEquals(Optional.empty(), read(Arrays.copyOf(text, text.length - 1)));
		assertEquals(Optional.empty(), read(join(text, text)));
	}

	/** A log line can show the text of a record, and a value of a node can be a credential. */
	@Test
	void toStringShowsNoValueOfANodeWhenTheJobMessageHasNodes() {
		String text = aJobMessage(nodes(NODES)).toString();

		assertTrue(text.contains(RUN), text);
		assertFalse(text.contains("cmdb.example.com"), text);
		assertFalse(text.contains("Größe"), text);
	}

	@Test
	void toStringShowsNoValueAndNoCiphertextOfAConnectorWhenItHasASecretAndAProxy() {
		ConnectorData connector = aConnector(
				new ProxyData("http://proxy.acme.com:3128", "oc-proxy", PROXY_CIPHERTEXT, List.of()));

		for (String text : List.of(connector.toString(), connector.proxy().toString())) {
			assertFalse(text.contains("tickets.example.com"), text);
			assertFalse(text.contains("proxy.acme.com"), text);
			assertFalse(text.contains("oc-proxy"), text);
			assertFalse(text.contains(ITEM_CIPHERTEXT), text);
			assertFalse(text.contains(PROXY_CIPHERTEXT), text);
		}
	}

	@Test
	void toStringShowsNoValueAndNoCiphertextOfAGlobalVariableWhenItHasOne() {
		JobMessage message = aJobMessageWithGlobalVariables();

		for (String text : List.of(message.toString(), message.globalVariables().get("limits").toString(),
				message.globalVariables().get("chatToken").toString())) {
			assertFalse(text.contains("Größe"), text);
			assertFalse(text.contains(VARIABLE_CIPHERTEXT), text);
			assertFalse(text.contains(PROXY_CIPHERTEXT), text);
		}
	}

	@Test
	void toStringShowsNoValueOfTheCallWhenTheJobMessageHasStartData() {
		JobMessage message = aJobMessageWithStartData();

		for (String text : List.of(message.toString(), message.startData().toString())) {
			for (String value : List.of("srv1", "ticket-created", "Größe")) {
				assertFalse(text.contains(value), text);
			}
		}
	}

	@Test
	void toBytesStartsWithTheFormatNumberAndTheRunIdWhenAPersonReadsThem() {
		String start = new String(new JobMessageStart(1, RUN).toBytes(), StandardCharsets.US_ASCII);

		assertTrue(start.matches("1\\W+" + RUN + "\\W*"), start);
	}

	/** The bytes after the start can look like a part of the run ID, because they are encrypted. */
	@ParameterizedTest(name = "format {0}")
	@ValueSource(ints = { 1, 2, 10 })
	void readFromGivesTheFormatNumberAndTheRunIdWhenOtherBytesFollow(int format) {
		JobMessageStart start = new JobMessageStart(format, RUN);

		for (String next : List.of("", "0a1b", " 7", "\n", "\u0000\u00ff")) {
			byte[] jobMessage = join(start.toBytes(), next.getBytes(StandardCharsets.ISO_8859_1));
			assertEquals(Optional.of(start), JobMessageStart.readFrom(jobMessage));
		}
	}

	/** The run ID is the name of a folder and a part of a log line, so a text with another form is no run ID. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "../../etc/passwd", "4f9a/0c27", "4F9A0C27D1B84E6FA35C70D21E98B6F3", "größe", "" })
	void readFromGivesNothingWhenTheRunIdHasAnotherForm(String run) {
		String start = new String(new JobMessageStart(1, RUN).toBytes(), StandardCharsets.UTF_8);

		byte[] changed = start.replace(RUN, run).getBytes(StandardCharsets.UTF_8);

		assertEquals(Optional.empty(), JobMessageStart.readFrom(join(changed, new byte[200])));
	}

	@Test
	void readFromGivesNothingWhenTheBytesHaveNoCompleteStart() {
		byte[] start = new JobMessageStart(1, RUN).toBytes();
		int endOfTheRunId = new String(start, StandardCharsets.US_ASCII).indexOf(RUN) + RUN.length();

		for (int length = 0; length < endOfTheRunId; length++) {
			assertEquals(Optional.empty(), JobMessageStart.readFrom(Arrays.copyOf(start, length)),
					"the first " + length + " bytes");
		}
		assertEquals(Optional.empty(), JobMessageStart.readFrom(join(new byte[] { 'x' }, start)));
		assertEquals(Optional.empty(), JobMessageStart.readFrom(new byte[200]));
	}

	private static JobMessage aJobMessage(Map<String, Object> nodes) {
		return aJobMessage(nodes, ORDER);
	}

	private static JobMessage aJobMessage(Map<String, Object> nodes, List<OrderEntry> order) {
		return aJobMessage(nodes, order, Map.of(), Map.of());
	}

	private static JobMessage aJobMessage(Map<String, Object> nodes, List<OrderEntry> order,
			Map<String, ConnectorData> connectors, Map<String, Operation> operations) {
		return aJobMessage(nodes, order, connectors, operations, Map.of(), null);
	}

	private static JobMessage aJobMessageWith(Map<String, GlobalVariableData> globalVariables, ProxyData globalProxy) {
		return aJobMessage(nodes(NODES), ORDER, Map.of(), Map.of(), globalVariables, globalProxy);
	}

	private static JobMessage aJobMessage(RunLimits limits) {
		return aJobMessage(nodes(NODES), ORDER, Map.of(), Map.of(), Map.of(), null, limits);
	}

	private static JobMessage aJobMessage(Map<String, Object> nodes, List<OrderEntry> order,
			Map<String, ConnectorData> connectors, Map<String, Operation> operations,
			Map<String, GlobalVariableData> globalVariables, ProxyData globalProxy) {
		return aJobMessage(nodes, order, connectors, operations, globalVariables, globalProxy,
				new RunLimits(20, 5, 1000, 500, 6, 10_000, 5, 128, 24, 3));
	}

	private static JobMessage aJobMessage(Map<String, Object> nodes, List<OrderEntry> order,
			Map<String, ConnectorData> connectors, Map<String, Operation> operations,
			Map<String, GlobalVariableData> globalVariables, ProxyData globalProxy, RunLimits limits) {
		return new JobMessage(RUN, TenantId.of("acme"), "user", Instant.parse("2030-01-02T03:00:00Z"), nodes, order,
				connectors, operations, globalVariables, globalProxy, new RunSettings("Europe/Berlin", 86_400, false),
				limits, null);
	}

	/** The body is a text for the form, also when it is JSON. */
	private static JobMessage aJobMessageWithStartData() {
		return new JobMessage(RUN, TenantId.of("acme"), "webhook", Instant.parse("2030-01-02T03:00:00Z"), nodes(NODES),
				ORDER, Map.of(), Map.of(), Map.of(), null, new RunSettings("Europe/Berlin", 86_400, false),
				new RunLimits(20, 5, 1000, 500, 6, 10_000, 5, 128, 24, 3),
				new RunStartData(Map.of("host", List.of("srv1"), "tag", List.of("a", "b"), "empty", List.of("")),
						Map.of("X-Event", List.of("ticket-created"), "Accept",
								List.of("text/html", "application/json")),
						"{ \"title\": \"Größe 日本 🚀 \\n </script>\" }\r\n\u0001"));
	}

	/** A value of each JSON type, also at a lower level, a secret with 2 addresses, and a global proxy with its password. */
	private static JobMessage aJobMessageWithGlobalVariables() {
		Map<String, Object> limits = nodes("""
				{ "z": 1, "a.b": [ null, true, {}, [ "Größe" ] ], "": "" }
				""");
		return aJobMessageWith(Map.of("limits", aGlobalVariable(limits), "team", aGlobalVariable("Größe 日本"), "count",
				aGlobalVariable(5), "active", aGlobalVariable(false), "ids", aGlobalVariable(List.of(1, 2)), "nothing",
				aGlobalVariable(null), "chatToken",
				new GlobalVariableData(null, VARIABLE_CIPHERTEXT,
						Set.of("https://chat.example.com:443", "http://localhost:8080"))),
				new ProxyData("http://proxy.acme.com:3128", "oc-proxy", PROXY_CIPHERTEXT, List.of("localhost", "*.acme.com")));
	}

	/** A global variable that is not secret. */
	private static GlobalVariableData aGlobalVariable(Object value) {
		return new GlobalVariableData(value, null, Set.of());
	}

	private static JobMessage aJobMessageWithConnectors() {
		String url = "http://proxy.acme.com:3128";
		return aJobMessage(nodes(NODES), ORDER,
				Map.of("6f1c2a", aConnector(
						new ProxyData(url, "oc-proxy", PROXY_CIPHERTEXT, List.of("localhost", "*.acme.com"))),
						"8b20d4", aConnector(new ProxyData(url, null, null, List.of())), "c3e5f7", aConnector(null)),
				Map.of("getTickets_1", SEARCH, "getTickets_2", LIST_WITH_A_HEADER, "getTickets_3", LIST_WITH_A_FIELD));
	}

	/** A field with a name at the top level, or in an object. */
	private static Field aField(String name, String type, Object defaultValue) {
		return new Field(name, null, type, null, null, null, null, null, defaultValue);
	}

	/** The config has a computed item with an encode, and 2 step items: the lifetime is a number, and then a text. */
	private static ConnectorData aConnector(ProxyData proxy) {
		return new ConnectorData(
				List.of(new ConfigItem("url", "public", true, null, null, null),
						new ConfigItem("username", "public", null, null, null, null),
						new ConfigItem("apiKey", "protected", null, null, null, null),
						new ConfigItem("basicAuth", "private", null, "base64", null, "{username}:{apiKey}"),
						new ConfigItem("token", "private", null, null, 3600, "{#login.body.$.access_token}"),
						new ConfigItem("session", "private", null, null, "{#login.body.$.expires_in}",
								"{#login.header.$.X-Session}")),
				List.of(LOGIN), Map.of("url", "https://tickets.example.com", "api.version", ""),
				Set.of("https://tickets.example.com:443", "http://localhost:8080"), 45, false, proxy,
				null,
				List.of(new RefusalRule("200", "THROTTLED"), new RefusalRule("503", null)),
				Map.of("apiKey", ITEM_CIPHERTEXT));
	}

	/** The object of the text has exactly its fields: the reader refuses 1 more field, and each field that is missing. */
	private static void assertRefusedWithAnotherFieldOrOneFieldLess(ObjectNode json, JsonPointer object)
			throws IOException {
		ObjectNode changed = json.deepCopy();
		((ObjectNode) changed.at(object)).put("unknown", 1);
		assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(changed)), object + " with an unknown field");
		for (Map.Entry<String, JsonNode> field : json.at(object).properties()) {
			changed = json.deepCopy();
			((ObjectNode) changed.at(object)).remove(field.getKey());
			assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(changed)), object + " without " + field.getKey());
		}
	}

	/** The place of each object of the 2 parts that is not {@link #KEYED_BY_DATA}, also inside another one. */
	private static List<JsonPointer> objectsOfTheConnectorsAndTheOperations(JsonNode json) {
		List<JsonPointer> objects = new ArrayList<>();
		Deque<JsonPointer> open = new ArrayDeque<>(
				List.of(JsonPointer.compile("/connectors"), JsonPointer.compile("/operations")));
		while (!open.isEmpty()) {
			JsonPointer place = open.pop();
			JsonNode value = json.at(place);
			if (value.isObject() && !KEYED_BY_DATA.contains(place.last().getMatchingProperty())) {
				objects.add(place);
			}
			value.properties().forEach(field -> open.push(place.appendProperty(field.getKey())));
			for (int index = 0; value.isArray() && index < value.size(); index++) {
				open.push(place.appendIndex(index));
			}
		}
		return objects;
	}

	private static Map<String, Object> nodes(String json) {
		try {
			return JSON.readValue(json, new TypeReference<>() {
			});
		}
		catch (IOException notJson) {
			throw new IllegalArgumentException("The nodes of the test are not JSON.", notJson);
		}
	}

	private static byte[] textOf(JobMessage message) throws IOException {
		ByteArrayOutputStream json = new ByteArrayOutputStream();
		JobMessageForm.write(message, json);
		return json.toByteArray();
	}

	private static Optional<JobMessage> read(byte[] json) throws IOException {
		return JobMessageForm.read(new ByteArrayInputStream(json));
	}

	private static byte[] join(byte[] first, byte[] second) {
		byte[] both = Arrays.copyOf(first, first.length + second.length);
		System.arraycopy(second, 0, both, first.length, second.length);
		return both;
	}

}
