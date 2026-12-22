package io.opencelium.core.workflow.shared;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The strict reader of the body of a workflow. A body is exactly 1 JSON object. A key that occurs 2 times in 1 object
 * refuses the full body at each depth, because a reader that keeps the last value loses a node without a message; the
 * same key in 2 objects is correct. A read body has each key, the order of the nodes and each digit of a number, as the
 * HTTP client sent them. Its text shows no value, because a value can be a credential and a log line can show the text.
 */
class WorkflowBodyTest {

	@Test
	void parseGivesEachValueWithItsJsonTypeWhenTheBodyIsOneJsonObject() {
		Map<String, Object> fields = fieldsOf("""
				{ "text": "open", "yes": true, "none": null, "list": ["a", null, { "b": false }], "object": { "c": "d" } }
				""");

		assertThat(fields).containsOnlyKeys("text", "yes", "none", "list", "object")
			.containsEntry("text", "open")
			.containsEntry("yes", true)
			.containsEntry("none", null)
			.containsEntry("object", Map.of("c", "d"));
		assertThat(fields.get("list")).asInstanceOf(InstanceOfAssertFactories.LIST)
			.containsExactly("a", null, Map.of("b", false));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "7", "-12", "1.50", "1234567890123456789012345678901234",
			"1.234567890123456789012345678901234" })
	void parseKeepsEachDigitWhenAValueIsANumber(String number) {
		Map<String, Object> fields = fieldsOf("{ \"value\": " + number + " }");

		assertThat(fields.get("value")).isInstanceOf(Number.class).hasToString(number);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "a.b", "$set", "$ref", "_class", "%", "" })
	void parseKeepsTheKeyWhenItIsAKeyWithAMeaningForMongoDb(String key) {
		assertThat(fieldsOf("{ \"" + key + "\": \"x\" }")).containsExactly(Map.entry(key, "x"));
	}

	@Test
	void parseKeepsTheOrderOfTheKeysWhenTheyAreNotInAlphabeticalOrder() {
		assertThat(fieldsOf("{ \"z_1\": 1, \"a_1\": 2, \"m_1\": 3, \"b_1\": 4 }").keySet())
			.containsExactly("z_1", "a_1", "m_1", "b_1");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithARepeatedKey")
	void parseGivesNothingWhenAKeyOccursTwoTimesInOneObject(String place, String body) {
		assertThat(WorkflowBody.parse(body.getBytes(UTF_8))).isEmpty();
	}

	static Stream<Arguments> bodiesWithARepeatedKey() {
		return Stream.of(arguments("the body", "{ \"name\": \"A\", \"name\": \"B\" }"),
				arguments("an equal value", "{ \"name\": \"A\", \"name\": \"A\" }"),
				arguments("an alias in nodes",
						"{ \"draft\": { \"nodes\": { \"a_1\": { \"type\": \"parallel\" }, \"a_1\": {} } } }"),
				arguments("an alias with an escaped character",
						"{ \"draft\": { \"nodes\": { \"a_1\": {}, \"\\u0061_1\": {} } } }"),
				arguments("a field of a node",
						"{ \"draft\": { \"nodes\": { \"a_1\": { \"url\": \"x\", \"url\": \"y\" } } } }"),
				arguments("an object in a list of the body of a request",
						"{ \"draft\": { \"nodes\": { \"a_1\": { \"request\": { \"body\": [ { \"b\": 1, \"b\": 2 } ] } } } } }"),
				arguments("the layout",
						"{ \"draft\": { \"layout\": { \"a_1\": { \"x\": 1 }, \"a_1\": { \"x\": 2 } } } }"));
	}

	@Test
	void parseGivesTheBodyWhenTheSameKeyIsInTwoObjects() {
		Map<String, Object> fields = fieldsOf(
				"{ \"name\": \"A\", \"first\": { \"name\": \"B\" }, \"second\": { \"name\": \"C\" } }");

		assertThat(fields).containsExactly(Map.entry("name", "A"), Map.entry("first", Map.of("name", "B")),
				Map.entry("second", Map.of("name", "C")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "   ", "nodes", "null", "5", "\"text\"", "[]", "[ { \"name\": \"A\" } ]",
			"{ \"name\": \"A\"", "{ name: \"A\" }", "{ \"name\": \"A\", }", "{ \"name\": \"A\" } x",
			"{ \"name\": \"A\" } { \"name\": \"B\" }" })
	void parseGivesNothingWhenTheBodyIsNotExactlyOneJsonObject(String body) {
		assertThat(WorkflowBody.parse(body.getBytes(UTF_8))).isEmpty();
	}

	/** The parser refuses a body that costs much time or memory: 501 levels, a very long key and a very long number. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesAboveALimitOfTheParser")
	void parseGivesNothingWhenTheBodyIsAboveALimitOfTheParser(String limit, String body) {
		assertThat(WorkflowBody.parse(body.getBytes(UTF_8))).isEmpty();
	}

	static Stream<Arguments> bodiesAboveALimitOfTheParser() {
		return Stream.of(arguments("501 levels", "{ \"a\": " + "[".repeat(500) + "]".repeat(500) + " }"),
				arguments("a key of 60,000 characters", "{ \"" + "k".repeat(60_000) + "\": 1 }"),
				arguments("a number of 1,001 characters", "{ \"a\": " + "1".repeat(1_001) + " }"));
	}

	@Test
	void parseGivesTheBodyWhenItHas500Levels() {
		assertThat(fieldsOf("{ \"a\": " + "[".repeat(499) + "]".repeat(499) + " }")).containsOnlyKeys("a");
	}

	@Test
	void toStringShowsNoValueWhenTheBodyHasValues() {
		String header = "Key-" + UUID.randomUUID();
		String nested = "Key-" + UUID.randomUUID();
		Map<String, Object> node = Map.of("type", "request", "request",
				Map.of("header", Map.of("X-Api-Key", header), "body", List.of(Map.of("text", nested))));
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("name", "Sync tickets");
		fields.put("draft", Map.of("nodes", Map.of("request_1", node)));

		assertThat(new WorkflowBody(fields).toString()).as("the text of the body").doesNotContain(header)
			.doesNotContain(nested);
	}

	private static Map<String, Object> fieldsOf(String body) {
		return WorkflowBody.parse(body.getBytes(UTF_8)).orElseThrow().fields();
	}

}
