package io.opencelium.core.variables.edit;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.variables.edit.ChangeBody.Examined;
import io.opencelium.core.variables.shared.FieldError;
import io.opencelium.core.variables.shared.FieldProblem;
import io.opencelium.core.variables.shared.GlobalVariableBody;
import io.opencelium.core.variables.shared.GlobalVariableView;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The body of a change of a global variable that is not secret: {@code name}, {@code value} and {@code description},
 * with the rules of the fields of a make. Only the fields of the body change: a field that the body does not have stays
 * as it is. A {@code null} is the new value for {@code value}, it removes the description, and it breaks the rule of
 * the name, because a name is necessary and has no default. A field that a global variable does not have is an unknown
 * field, also with {@code null}. The examination names each field that breaks a rule. The text of the examined fields
 * shows none of them, because no log line can hold a value of a global variable. {@code acceptAddresses} as
 * {@code true} needs a new value, and it is not permitted for a secret global variable.
 */
class ChangeBodyTest {

	/** The global variable before the change: each field has a value that no change of the tests gives. */
	private static final GlobalVariableView CURRENT = aView("6f1c2a", "defaultTeam", "Support",
			"The team of a new ticket.", "alice", AccessLevel.ADMIN, 3);

	private static final GlobalVariableView CURRENT_SECRET = new GlobalVariableView("9b3e07", "deskKey", "****", null,
			null, true, List.of("https://desk.example.com:443"), "alice", AccessLevel.ADMIN, 3);

	@Test
	void examineGivesTheNewValueAndKeepsTheNameAndTheDescriptionWhenTheBodyHasOnlyTheValue() {
		assertThat(examine(Map.of("value", "Sales")))
			.isEqualTo(accepted("defaultTeam", "Sales", "The team of a new ticket."));
	}

	@Test
	void examineGivesTheNewNameAndKeepsTheValueAndTheDescriptionWhenTheBodyHasOnlyTheName() {
		assertThat(examine(Map.of("name", "firstTeam")))
			.isEqualTo(accepted("firstTeam", "Support", "The team of a new ticket."));
	}

	@Test
	void examineGivesTheNewDescriptionAndKeepsTheNameAndTheValueWhenTheBodyHasOnlyTheDescription() {
		assertThat(examine(Map.of("description", "The team of the tests.")))
			.isEqualTo(accepted("defaultTeam", "Support", "The team of the tests."));
	}

	@Test
	void examineGivesEachNewFieldWhenTheBodyHasEachField() {
		assertThat(examine(Map.of("name", "firstTeam", "value", "Sales", "description", "The team of the tests.")))
			.isEqualTo(accepted("firstTeam", "Sales", "The team of the tests."));
	}

	/** A body without the field {@code value} keeps the value, so the 2 bodies give 2 results. */
	@Test
	void examineGivesTheValueNullWhenTheBodyGivesNullForTheValue() {
		assertThat(examine(field("value", null)))
			.isEqualTo(accepted("defaultTeam", null, "The team of a new ticket."));
	}

	@Test
	void examineGivesNoDescriptionWhenTheBodyGivesNullForTheDescription() {
		assertThat(examine(field("description", null)))
			.isEqualTo(accepted("defaultTeam", "Support", null));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("jsonValues")
	void examineGivesTheNewValueAsItIsWhenTheValueIsAJsonValueInTheLimits(String form, Object value) {
		assertThat(examine(Map.of("value", value)))
			.isEqualTo(accepted("defaultTeam", value, "The team of a new ticket."));
	}

	static Stream<Arguments> jsonValues() {
		return Stream.of(arguments("an empty text", ""), arguments("a boolean", false), arguments("a number", 5),
				arguments("a number of 34 digits", new BigDecimal("1.234567890123456789012345678901230")),
				arguments("a list", List.of("a", List.of(1, 2))), arguments("an empty object", Map.of()),
				arguments("keys with a meaning for the database", Map.of("a.b", 1, "$set", 2, "_class", "x")),
				arguments("100 levels", inLists("x", 100)));
	}

	/**
	 * A text of 1,000 characters outside the Basic Multilingual Plane has 2,000 UTF-16 units, and it is still at the
	 * limit: the limit counts code points.
	 */
	@Test
	void examineGivesTheFieldsWhenTheNameAndTheDescriptionHaveTheirLargestLength() {
		String name = "n".repeat(100);
		String description = "\uD83D\uDE00".repeat(1_000);

		assertThat(examine(Map.of("name", name, "description", description)))
			.isEqualTo(accepted(name, "Support", description));
	}

	/** Each body also has a correct new value, which does not make the body correct. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("otherFields")
	void examineGivesUnknownFieldWhenTheBodyHasAFieldThatAChangeDoesNotHave(String form, String field, Object value) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("value", "Sales");
		body.put(field, value);

		assertRefused(examine(body), new FieldError(field, FieldProblem.UNKNOWN_FIELD));
	}

	static Stream<Arguments> otherFields() {
		return Stream.of(arguments("a global variable key", "key", "9b3e07"), arguments("an owner", "owner", "bob"),
				arguments("an owner that is null", "owner", null), arguments("an access level", "access", "admin"),
				arguments("a misspelled field", "valeu", "Sales"),
				arguments("a name in upper case", "NAME", "firstTeam"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("ruleBreaks")
	void examineGivesTheProblemOfTheFieldWhenAFieldBreaksARule(String form, String field, Object value,
			FieldProblem problem) {
		assertRefused(examine(field(field, value)), new FieldError(field, problem));
	}

	static Stream<Arguments> ruleBreaks() {
		return Stream.of(arguments("a name that is null", "name", null, FieldProblem.MISSING_FIELD),
				arguments("an empty name", "name", "", FieldProblem.OUTSIDE_LIMITS),
				arguments("a name of 101 characters", "name", "n".repeat(101), FieldProblem.OUTSIDE_LIMITS),
				arguments("a name with a dot", "name", "default.team", FieldProblem.WRONG_FORM),
				arguments("a name that is a number", "name", 42, FieldProblem.WRONG_TYPE),
				arguments("a value of 101 levels", "value", inLists("x", 101), FieldProblem.OUTSIDE_LIMITS),
				arguments("a value with 35 digits", "value", new BigInteger("12345678901234567890123456789012345"),
						FieldProblem.OUTSIDE_LIMITS),
				arguments("a key with the character U+0000", "value", Map.of("a\u0000b", 1),
						FieldProblem.CONTROL_CHARACTER),
				arguments("a value with half of a surrogate pair", "value", "x\uD83D", FieldProblem.WRONG_FORM),
				arguments("a description of 1,001 characters", "description", "d".repeat(1_001),
						FieldProblem.OUTSIDE_LIMITS),
				arguments("a description that is a number", "description", 42, FieldProblem.WRONG_TYPE),
				arguments("a description with half of a surrogate pair", "description", "x\uD83D",
						FieldProblem.WRONG_FORM));
	}

	@ParameterizedTest(name = "acceptAddresses: {0}")
	@NullSource
	@ValueSource(booleans = { true, false })
	void examineGivesTheNewValueWhenTheBodyAlsoHasAcceptAddresses(Boolean acceptAddresses) {
		Map<String, Object> body = field("acceptAddresses", acceptAddresses);
		body.put("value", "Sales");

		assertThat(examine(body)).isEqualTo(accepted("defaultTeam", "Sales", "The team of a new ticket."));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesThatCannotAcceptAddresses")
	void examineRefusesTheBodyWhenAcceptAddressesIsTrueWithoutAValueOrForASecret(String form,
			GlobalVariableView current, Map<String, Object> body, FieldError error) {
		assertRefused(new ChangeBody(new GlobalVariableBody(body)).examine(current), error);
	}

	static Stream<Arguments> bodiesThatCannotAcceptAddresses() {
		return Stream.of(
				arguments("no other field", CURRENT, Map.of("acceptAddresses", true),
						new FieldError("value", FieldProblem.MISSING_FIELD)),
				arguments("only a description", CURRENT,
						Map.of("description", "The team of the tests.", "acceptAddresses", true),
						new FieldError("value", FieldProblem.MISSING_FIELD)),
				arguments("a secret global variable", CURRENT_SECRET,
						Map.of("value", "Key-" + UUID.randomUUID(), "acceptAddresses", true),
						new FieldError("acceptAddresses", FieldProblem.NOT_PERMITTED)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesOfAnotherType")
	void examineGivesWrongTypeWhenAcceptAddressesIsNotABoolean(String form, Object acceptAddresses) {
		assertRefused(examine(Map.of("value", "Sales", "acceptAddresses", acceptAddresses)),
				new FieldError("acceptAddresses", FieldProblem.WRONG_TYPE));
	}

	static Stream<Arguments> valuesOfAnotherType() {
		return Stream.of(arguments("a text", "true"), arguments("a number", 1));
	}

	@Test
	void examineNamesEachFieldWhenFourFieldsBreakARule() {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("name", "1team");
		body.put("value", inLists("x", 101));
		body.put("description", 42);
		body.put("colour", "red");

		assertRefused(examine(body), new FieldError("name", FieldProblem.WRONG_FORM),
				new FieldError("value", FieldProblem.OUTSIDE_LIMITS),
				new FieldError("description", FieldProblem.WRONG_TYPE),
				new FieldError("colour", FieldProblem.UNKNOWN_FIELD));
	}

	@Test
	void toStringShowsNoFieldWhenTheExaminedFieldsHaveValues() {
		String name = "Name-" + UUID.randomUUID();
		String value = "Value-" + UUID.randomUUID();
		String description = "Description-" + UUID.randomUUID();

		String text = accepted(name, Map.of("text", value), description).toString();

		assertThat(text).as("the text of the examined fields").doesNotContain(name)
			.doesNotContain(value)
			.doesNotContain(description);
	}

	/** The read form of a global variable without a workflow limit that is not secret. */
	private static GlobalVariableView aView(String key, String name, Object value, String description, String owner,
			AccessLevel access, long revision) {
		return new GlobalVariableView(key, name, value, description, null, false, null, owner, access, revision);
	}

	/** The examined fields of a global variable without a workflow limit that is not secret. */
	private static Examined.Accepted accepted(String name, Object value, String description) {
		return new Examined.Accepted(name, value, description, null, false, null);
	}

	private static Examined examine(Map<String, Object> fields) {
		return new ChangeBody(new GlobalVariableBody(fields)).examine(CURRENT);
	}

	private static void assertRefused(Examined examined, FieldError... errors) {
		assertThat(examined).as("the examined body").isInstanceOfSatisfying(Examined.Refused.class,
				refused -> assertThat(refused.errors()).as("the errors").containsExactlyInAnyOrder(errors));
	}

	/** A body with 1 field; {@link Map#of} refuses a {@code null} value, and a JSON {@code null} is one. */
	private static Map<String, Object> field(String field, Object value) {
		Map<String, Object> fields = new HashMap<>();
		fields.put(field, value);
		return fields;
	}

	/** The JSON value in lists; the outer list is the first level. */
	private static Object inLists(Object value, int lists) {
		Object nested = value;
		for (int level = 0; level < lists; level++) {
			nested = List.of(nested);
		}
		return nested;
	}

}
