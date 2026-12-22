package io.opencelium.core.variables.shared;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The rules of the fields of a global variable. The name has the form of an ID of an invoker: 1 to 100 characters, an
 * ASCII letter first, and then only ASCII letters, digits, {@code _} and {@code -}. The value is each JSON value, also
 * {@code null}, with 100 levels or less, numbers with 34 digits or less and no key with the character U+0000. The
 * description is a text of 1,000 characters or less, or {@code null}. A value that breaks a rule gives 1 error with the
 * name of its field and the rule that it breaks, because the response shows the 2 of them.
 */
class FieldRulesTest {

	private final List<FieldError> errors = new ArrayList<>();

	/** The word {@code global} starts a reference to a global variable, but it is also a correct name of one. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "a", "Z", "defaultTeam", "DEFAULT_TEAM", "team-2_b", "a--", "global" })
	void nameGivesTheNameWhenItHasTheFormOfAnId(String name) {
		assertThat(FieldRules.name(name, errors)).isEqualTo(name);
		assertThat(errors).isEmpty();
	}

	@Test
	void nameGivesTheNameWhenItHas100Characters() {
		String name = "n".repeat(100);

		assertThat(FieldRules.name(name, errors)).isEqualTo(name);
		assertThat(errors).isEmpty();
	}

	/** An empty name and a name of 101 characters break the length, and each other text here breaks the form. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectNames")
	void nameNamesTheFieldAndTheProblemWhenTheValueIsNoId(String form, Object value, FieldProblem problem) {
		assertThat(FieldRules.name(value, errors)).isNull();
		assertThat(errors).containsExactly(new FieldError("name", problem));
	}

	static Stream<Arguments> incorrectNames() {
		return Stream.of(arguments("null", null, FieldProblem.MISSING_FIELD),
				arguments("an empty text", "", FieldProblem.OUTSIDE_LIMITS),
				arguments("101 characters", "n".repeat(101), FieldProblem.OUTSIDE_LIMITS),
				arguments("a digit first", "1team", FieldProblem.WRONG_FORM),
				arguments("an underscore first", "_team", FieldProblem.WRONG_FORM),
				arguments("a hyphen first", "-team", FieldProblem.WRONG_FORM),
				arguments("a space", "default team", FieldProblem.WRONG_FORM),
				arguments("a space at the end", "team ", FieldProblem.WRONG_FORM),
				arguments("a line feed at the end", "team\n", FieldProblem.WRONG_FORM),
				arguments("a dot", "default.team", FieldProblem.WRONG_FORM),
				arguments("a dollar sign", "team$", FieldProblem.WRONG_FORM),
				arguments("a letter that is not ASCII", "t\u00E9am", FieldProblem.WRONG_FORM),
				arguments("a digit that is not ASCII", "team\u0663", FieldProblem.WRONG_FORM),
				arguments("a number", 42, FieldProblem.WRONG_TYPE),
				arguments("a boolean", true, FieldProblem.WRONG_TYPE),
				arguments("a list", List.of("team"), FieldProblem.WRONG_TYPE),
				arguments("an object", Map.of("name", "team"), FieldProblem.WRONG_TYPE));
	}

	/** Only an object and a list are a level, so a text in 100 lists has 100 levels. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("correctValues")
	void valueGivesNoErrorWhenItIsAJsonValueInTheLimits(String form, Object value) {
		FieldRules.value(value, errors);

		assertThat(errors).isEmpty();
	}

	static Stream<Arguments> correctValues() {
		Map<String, Object> withNull = new HashMap<>();
		withNull.put("none", null);
		return Stream.of(arguments("null", null), arguments("a text", "Support"), arguments("an empty text", ""),
				arguments("true", true), arguments("an integer", 42), arguments("a long", 3_000_000_000L),
				arguments("an integer of 34 digits", new BigInteger("1234567890123456789012345678901234")),
				arguments("a negative number of 34 digits", new BigDecimal("-1.234567890123456789012345678901234")),
				arguments("an exponent of 400", new BigDecimal("1E+400")),
				arguments("the largest exponent for 1 digit", new BigDecimal("1E+6111")),
				arguments("the smallest exponent", new BigDecimal("1E-6176")),
				arguments("a full surrogate pair in a text and in a key", Map.of("\uD83D\uDE00", "\uD83D\uDE00")),
				arguments("an empty list", List.of()),
				arguments("an empty object", Map.of()), arguments("an object with null", withNull),
				arguments("keys with a meaning for the database",
						Map.of("a.b", 1, "$set", 2, "_class", "x", "", 3, "%", 4)),
				arguments("a text with the character U+0000", "a\0b"), arguments("100 lists", lists(100)),
				arguments("100 objects", objects(100)), arguments("a text in 100 lists", inLists("Support", 100)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesOutsideTheLimits")
	void valueNamesTheFieldAndTheProblemOneTimeWhenItIsOutsideTheLimits(String form, Object value,
			FieldProblem problem) {
		FieldRules.value(value, errors);

		assertThat(errors).containsExactly(new FieldError("value", problem));
	}

	/**
	 * The database cannot keep each number with few digits: it refuses an exponent, or it changes the digits. It also
	 * changes half of a surrogate pair into another character. A read must give the value of the make, so core refuses
	 * these values.
	 */
	static Stream<Arguments> valuesOutsideTheLimits() {
		BigInteger digits35 = new BigInteger("12345678901234567890123456789012345");
		return Stream.of(arguments("101 lists", lists(101), FieldProblem.OUTSIDE_LIMITS),
				arguments("101 objects", objects(101), FieldProblem.OUTSIDE_LIMITS),
				arguments("an integer of 35 digits", digits35, FieldProblem.OUTSIDE_LIMITS),
				arguments("a number with a fraction and 35 digits",
						new BigDecimal("1.2345678901234567890123456789012345"), FieldProblem.OUTSIDE_LIMITS),
				arguments("35 digits that end with zeros", BigInteger.TEN.pow(34), FieldProblem.OUTSIDE_LIMITS),
				arguments("a number that is too large", new BigDecimal("1E+7000"), FieldProblem.OUTSIDE_LIMITS),
				arguments("a number that is too small", new BigDecimal("-1E-7000"), FieldProblem.OUTSIDE_LIMITS),
				arguments("a very large exponent", new BigDecimal("1E+999999999"), FieldProblem.OUTSIDE_LIMITS),
				arguments("a number that gets more digits in the database", new BigDecimal("1E+6144"),
						FieldProblem.OUTSIDE_LIMITS),
				arguments("a number that loses a digit in the database", new BigDecimal("10E-6177"),
						FieldProblem.OUTSIDE_LIMITS),
				arguments("a zero that gets another exponent in the database", new BigDecimal("0E+7000"),
						FieldProblem.OUTSIDE_LIMITS),
				arguments("half of a surrogate pair in a text", "a\uD83D", FieldProblem.WRONG_FORM),
				arguments("the 2 halves of a surrogate pair in the wrong order", "\uDE00\uD83D",
						FieldProblem.WRONG_FORM),
				arguments("half of a surrogate pair in a key in a list", List.of(Map.of("\uD83D", 1)),
						FieldProblem.WRONG_FORM),
				arguments("35 digits in a list in an object", Map.of("a", List.of(1, digits35)),
						FieldProblem.OUTSIDE_LIMITS),
				arguments("the character U+0000 in a key", Map.of("a\0b", 1), FieldProblem.CONTROL_CHARACTER),
				arguments("the character U+0000 in a key in a list", List.of(Map.of("a", Map.of("\0", 1))),
						FieldProblem.CONTROL_CHARACTER),
				arguments("2 numbers of 35 digits", List.of(digits35, digits35), FieldProblem.OUTSIDE_LIMITS));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", " ", "The team of a new ticket.\nChange it in 1 place." })
	void descriptionGivesTheTextAsItIsWhenItIsInTheLimit(String description) {
		assertThat(FieldRules.description(description, errors)).isEqualTo(description);
		assertThat(errors).isEmpty();
	}

	@Test
	void descriptionGivesTheTextWhenItHas1000Characters() {
		String description = "d".repeat(1_000);

		assertThat(FieldRules.description(description, errors)).isEqualTo(description);
		assertThat(errors).isEmpty();
	}

	@Test
	void descriptionGivesNoDescriptionAndNoErrorWhenItIsNull() {
		assertThat(FieldRules.description(null, errors)).isNull();
		assertThat(errors).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectDescriptions")
	void descriptionNamesTheFieldAndTheProblemWhenTheValueBreaksTheRule(String form, Object value,
			FieldProblem problem) {
		assertThat(FieldRules.description(value, errors)).isNull();
		assertThat(errors).containsExactly(new FieldError("description", problem));
	}

	static Stream<Arguments> incorrectDescriptions() {
		return Stream.of(arguments("1,001 characters", "d".repeat(1_001), FieldProblem.OUTSIDE_LIMITS),
				arguments("half of a surrogate pair", "The team \uD83D", FieldProblem.WRONG_FORM),
				arguments("a number", 42, FieldProblem.WRONG_TYPE), arguments("a boolean", false, FieldProblem.WRONG_TYPE),
				arguments("a list", List.of("d"), FieldProblem.WRONG_TYPE),
				arguments("an object", Map.of(), FieldProblem.WRONG_TYPE));
	}

	/** The response names each field that breaks a rule, so a rule must not remove the error of an earlier field. */
	@Test
	void eachRuleAddsItsErrorToTheListWhenThreeFieldsBreakARule() {
		FieldRules.name("1team", errors);
		FieldRules.value(lists(101), errors);
		FieldRules.description(42, errors);

		assertThat(errors).containsExactly(new FieldError("name", FieldProblem.WRONG_FORM),
				new FieldError("value", FieldProblem.OUTSIDE_LIMITS),
				new FieldError("description", FieldProblem.WRONG_TYPE));
	}

	/** @return lists in each other; the outer list is the first level */
	private static Object lists(int levels) {
		return inLists(List.of(), levels - 1);
	}

	private static Object inLists(Object value, int lists) {
		Object inner = value;
		for (int list = 0; list < lists; list++) {
			inner = List.of(inner);
		}
		return inner;
	}

	/** @return objects in each other; the outer object is the first level */
	private static Object objects(int levels) {
		Map<String, Object> value = Collections.emptyMap();
		for (int level = 1; level < levels; level++) {
			value = Map.of("a", value);
		}
		return value;
	}

}
