package io.opencelium.common.transport;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * the form has.</li>
 * </ul>
 */
class JobMessageFormTest {

	private static final String RUN = "4f9a0c27d1b84e6fa35c70d21e98b6f3";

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

	@Test
	void readGivesTheSameJobMessageWhenWriteMadeTheText() throws IOException {
		JobMessage message = aJobMessage(nodes(NODES));

		assertEquals(Optional.of(message), read(textOf(message)));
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

	/** The number types of a stored node: a decimal has 34 digits or less, and it can be a large whole number. */
	static Stream<Number> numbersOfEachType() {
		return Stream.of(0, -7, Integer.MAX_VALUE, Long.MIN_VALUE, new BigDecimal("0.10"), new BigDecimal("-0.5"),
				new BigDecimal("1234567890123456789012345678.901234"),
				new BigDecimal("1234567890123456789012345678901234"), new BigDecimal("1E+3"),
				new BigDecimal("-1.50E-30"), new BigDecimal("1E+6000"));
	}

	@Test
	void writeGivesTheFieldsOfTheFormWhenTheJobMessageHasEachPart() throws IOException {
		JsonNode json = JSON.readTree(textOf(aJobMessage(nodes(NODES))));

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
				  "max-expression-memory-mb": 500, "max-expression-seconds": 6, "max-pages": 10000
				}
				"""), json.path("limits"));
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
			"/workflow/order", "/workflow/order/0/alias", "/settings", "/settings/timeZone",
			"/settings/maxDurationSeconds", "/settings/fullLog", "/limits", "/limits/max-response-size-mb",
			"/limits/max-path-seconds", "/limits/max-path-memory-mb", "/limits/max-expression-memory-mb",
			"/limits/max-expression-seconds", "/limits/max-pages" })
	void readGivesNothingWhenAFieldOfTheFormIsMissing(String field) throws IOException {
		JobMessage message = aJobMessage(nodes(NODES));
		JsonNode json = JSON.readTree(textOf(message));
		assertEquals(Optional.of(message), read(JSON.writeValueAsBytes(json)));

		JsonPointer pointer = JsonPointer.compile(field);
		JsonNode removed = ((ObjectNode) json.at(pointer.head())).remove(pointer.last().getMatchingProperty());

		assertNotNull(removed, field);
		assertEquals(Optional.empty(), read(JSON.writeValueAsBytes(json)));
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
		return new JobMessage(RUN, TenantId.of("acme"), "user", Instant.parse("2030-01-02T03:00:00Z"), nodes, ORDER,
				new RunSettings("Europe/Berlin", 86_400, false), new RunLimits(20, 5, 1000, 500, 6, 10_000));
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
