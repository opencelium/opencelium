package io.opencelium.core.variables.shared;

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
 * The reader of the body of a request to a global variable. A body is exactly 1 JSON object. A key that occurs 2 times
 * in 1 object refuses the full body at each depth, because a reader that keeps the last value loses a part of the
 * value without a message; the same key in 2 objects is correct. A read body has each field, also a field with
 * {@code null}, and each digit of a number. Its text shows no value, because no log line can hold a value of a global
 * variable.
 */
class BodyReaderTest {

	@Test
	void readGivesEachFieldWithItsJsonTypeWhenTheBodyIsOneJsonObject() {
		Map<String, Object> fields = fieldsOf("""
				{ "name": "limit", "value": { "text": "open", "yes": true, "list": ["a", null, { "b": false }] },
				  "description": null }
				""");

		assertThat(fields).containsOnlyKeys("name", "value", "description")
			.containsEntry("name", "limit")
			.containsEntry("description", null);
		assertThat(fields.get("value")).asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
			.containsOnlyKeys("text", "yes", "list")
			.containsEntry("text", "open")
			.containsEntry("yes", true)
			.extractingByKey("list", InstanceOfAssertFactories.LIST)
			.containsExactly("a", null, Map.of("b", false));
	}

	/** A missing value breaks a rule, and a value that is {@code null} does not, so the reader keeps them apart. */
	@Test
	void readKeepsAMissingFieldAndANullFieldApartWhenTheValueIsNullOrMissing() {
		assertThat(fieldsOf("{ \"name\": \"limit\", \"value\": null }")).containsEntry("value", null);
		assertThat(fieldsOf("{ \"name\": \"limit\" }")).doesNotContainKey("value");
	}

	/** The numbers with 35 digits are above the limit of a value, so the rules of the fields must see each digit. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "7", "-12", "1.5", "1234567890123456789012345678901234",
			"1.234567890123456789012345678901234", "12345678901234567890123456789012345",
			"1.2345678901234567890123456789012345" })
	void readKeepsEachDigitWhenTheValueIsANumber(String number) {
		assertThat(fieldsOf("{ \"value\": " + number + " }").get("value")).isInstanceOf(Number.class)
			.hasToString(number);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "a.b", "$set", "$ref", "_class", "%", "" })
	void readKeepsTheKeyWhenTheKeyHasAMeaningForTheDatabase(String key) {
		assertThat(fieldsOf("{ \"value\": { \"" + key + "\": \"x\" } }")).containsEntry("value", Map.of(key, "x"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithARepeatedKey")
	void readGivesNothingWhenAKeyOccursTwoTimesInOneObject(String place, String body) {
		assertThat(BodyReader.read(body.getBytes(UTF_8))).isEmpty();
	}

	static Stream<Arguments> bodiesWithARepeatedKey() {
		return Stream.of(arguments("the body", "{ \"name\": \"limit\", \"value\": 1, \"value\": 2 }"),
				arguments("an equal value", "{ \"name\": \"limit\", \"name\": \"limit\", \"value\": 1 }"),
				arguments("a key with an escaped character", "{ \"value\": { \"a\": 1, \"\\u0061\": 2 } }"),
				arguments("an object in the value", "{ \"value\": { \"max\": 1, \"max\": 2 } }"),
				arguments("an object in a list in the value", "{ \"value\": [ [ { \"b\": 1, \"b\": 2 } ] ] }"));
	}

	@Test
	void readGivesTheBodyWhenTheSameKeyIsInTwoObjects() {
		assertThat(fieldsOf("{ \"name\": \"limit\", \"value\": { \"name\": \"a\", \"value\": { \"name\": \"b\" } } }"))
			.containsOnly(Map.entry("name", "limit"),
					Map.entry("value", Map.of("name", "a", "value", Map.of("name", "b"))));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "   ", "limit", "null", "5", "\"text\"", "[]", "[ { \"name\": \"limit\" } ]",
			"{ \"name\": \"limit\"", "{ name: \"limit\" }", "{ \"name\": \"limit\", }", "{ \"name\": \"limit\" } x",
			"{ \"name\": \"limit\" } { \"name\": \"limit\" }", "{ \"value\": NaN }" })
	void readGivesNothingWhenTheBodyIsNotExactlyOneJsonObject(String body) {
		assertThat(BodyReader.read(body.getBytes(UTF_8))).isEmpty();
	}

	@Test
	void readGivesABodyWhoseTextShowsNoValueWhenTheBodyHasValues() {
		String text = "Value-" + UUID.randomUUID();
		String nested = "Value-" + UUID.randomUUID();
		String misplaced = "Value-" + UUID.randomUUID();

		GlobalVariableBody body = BodyReader.read("""
				{ "name": "limit", "value": { "text": "%s", "list": [ { "deep": "%s" } ] }, "colour": "%s" }
				""".formatted(text, nested, misplaced).getBytes(UTF_8)).orElseThrow();

		assertThat(body.toString()).as("the text of the body").doesNotContain(text)
			.doesNotContain(nested)
			.doesNotContain(misplaced);
	}

	private static Map<String, Object> fieldsOf(String body) {
		return BodyReader.read(body.getBytes(UTF_8)).orElseThrow().fields();
	}

}
