package io.opencelium.core.tenant.json;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.bson.Document;
import org.bson.RawBsonDocument;
import org.bson.codecs.DocumentCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The stored form of a JSON value in a tenant document. Each JSON value comes back from the database as it was, with
 * each digit of a number and each key. The database and its client give some keys a meaning, so a key that is empty,
 * that is {@code _class}, or that starts with {@code $} or {@code %} is stored with 1 more {@code %} at its start.
 * <p>
 * Each test writes the stored form into the bytes that the database keeps and reads the bytes again, so a type that
 * the database client cannot write fails the test.
 */
class StoredJsonTest {

	/** Keeps each digit of a number, so that 1.5 and 1.50 are not equal. */
	private static final JsonMapper JSON = JsonMapper.builder()
		.enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
		.disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
		.build();

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "\"Support\"", "\"\"", "\"a\\u0000b\"", "true", "false", "null", "{}", "[]",
			"[ \"a\", null, { \"b\": [ 1, 2 ] }, [] ]", "{ \"max\": 5, \"text\": \"x\", \"none\": null }" })
	void fromStoredGivesTheSameValueWhenTheDatabaseKeepsAJsonValue(String json) {
		assertThat(throughTheDatabase(json)).isEqualTo(JSON.readTree(json));
	}

	/** The largest number of an {@code int} and of a {@code long} are 2147483647 and 9223372036854775807. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "0", "42", "-7", "2147483648", "9223372036854775807", "9223372036854775808", "1.5", "1.50",
			"0.1", "1234567890123456789012345678901234", "-1.234567890123456789012345678901234", "1E+400",
			"1E+6111", "1E-6176" })
	void fromStoredGivesEachDigitWhenTheDatabaseKeepsANumber(String number) {
		assertThat(throughTheDatabase("{ \"list\": [ " + number + " ] }"))
			.isEqualTo(JSON.readTree("{ \"list\": [ " + number + " ] }"));
	}

	/** An object with {@code $ref} and {@code $id} is a database reference for the database client. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "{ \"a.b\": 1, \".\": 2, \"_id\": 3 }", "{ \"$set\": { \"$unset\": 1 } }",
			"{ \"_class\": \"java.lang.String\", \"%_class\": 1, \"%%_class\": 2 }",
			"{ \"$a\": 1, \"%$a\": 2, \"%%$a\": 3, \"a\": 4 }", "{ \"\": 1, \"%\": 2, \"%%\": 3 }",
			"[ { \"$ref\": \"users\", \"$id\": \"1\" } ]", "{ \"list\": [ { \"$oc_expr\": \"{#global.limit}\" } ] }" })
	void fromStoredGivesTheSameKeysWhenAKeyHasAMeaningForTheDatabase(String json) {
		assertThat(throughTheDatabase(json)).isEqualTo(JSON.readTree(json));
	}

	@Test
	void fromStoredGivesTheSameValueWhenTheValueHas100Levels() {
		String json = "[".repeat(100) + "]".repeat(100);

		assertThat(throughTheDatabase(json)).isEqualTo(JSON.readTree(json));
	}

	@ParameterizedTest(name = "''{0}'' is stored as ''{1}''")
	@CsvSource({ "'', %", "_class, %_class", "$set, %$set", "$, %$", "%, %%", "%a, %%a", "%_class, %%_class" })
	void toStoredAddsAPercentSignWhenTheDatabaseReservesTheKey(String key, String storedKey) {
		assertThat(storedKeysOf(key)).containsExactly(storedKey);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "max", "a.b", "a$b", "a%", "_id", "_Class", "_class2", "team name" })
	void toStoredKeepsTheKeyWhenTheDatabaseDoesNotReserveIt(String key) {
		assertThat(storedKeysOf(key)).containsExactly(key);
	}

	/** A log line can show the text of an exception and of its cause, so the 2 of them hold no part of the value. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesThatTheDatabaseChanges")
	void toStoredRefusesTheValueWithoutItsTextWhenTheDatabaseCannotKeepItAsItIs(String form, Object value,
			String part) {
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> StoredJson.toStored(Map.of("outer", List.of(value))))
			.withNoCause()
			.satisfies(refused -> assertThat(refused.getMessage()).doesNotContain(part));
	}

	static Stream<Arguments> valuesThatTheDatabaseChanges() {
		return Stream.of(arguments("an exponent that is too large", new BigDecimal("1E+7000"), "7000"),
				arguments("a number that gets more digits", new BigDecimal("1E+6144"), "6144"),
				arguments("a number of 35 digits", new BigDecimal("12345678901234567890123456789012345"), "12345"),
				arguments("half of a surrogate pair in a text", "Marker\uD83D", "Marker"),
				arguments("half of a surrogate pair in a key", Map.of("Marker\uD83D", 1), "Marker"));
	}

	/** The object with the key is in a list in an object, so the test also examines the depth of the rule. */
	private static Iterable<String> storedKeysOf(String key) {
		Document stored = read(write(StoredJson.toStored(Map.of("outer", List.of(Map.of(key, 1))))));
		return stored.get("value", Document.class).getList("outer", Document.class).getFirst().keySet();
	}

	/** Changes the JSON value into its stored form, writes and reads the bytes of the database, and changes it back. */
	private static JsonNode throughTheDatabase(String json) {
		Object value = JSON.readValue(json, Object.class);
		Object back = StoredJson.fromStored(read(write(StoredJson.toStored(value))).get("value"));
		return JSON.readTree(JSON.writeValueAsString(back));
	}

	private static RawBsonDocument write(Object stored) {
		return new RawBsonDocument(new Document("value", stored), new DocumentCodec());
	}

	private static Document read(RawBsonDocument bytes) {
		return bytes.decode(new DocumentCodec());
	}

}
