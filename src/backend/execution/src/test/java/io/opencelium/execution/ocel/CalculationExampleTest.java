package io.opencelium.execution.ocel;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.ocel.CalculationResult.Failed;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.CalculationFixture;
import io.opencelium.execution.testsupport.fixture.JsonFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Some expressions to try by hand. The test calculates each expression of {@link #CONDITIONS}, {@link #ITEMS},
 * {@link #VALUES}, {@link #SEARCHES} and {@link #FUNCTIONS}. It prints the result and the questions that the calculation
 * asked the run: a value as JSON, an error with its position, its reason and its message, or the refusal of an expression
 * without a calculation. To see another result, change the expressions or the limits and run
 * {@code ./gradlew :execution:test --tests "*CalculationExampleTest" --info}.
 * <p>
 * The run has these values:
 * <ul>
 * <li>The response body of {@code getUser_1} is {@link #USER}, so <code>{#getUser_1.rs.body.$.email}</code> is
 * missing.</li>
 * <li>The response body of {@code large_1} is a text of 20 MB with only the letter {@code a}.</li>
 * <li>The global variable {@code token} is secret, and the test never prints it.</li>
 * </ul>
 * Another reference is an error of the test: add its value to {@link #aRun()}.
 */
class CalculationExampleTest {

	private static final int MEMORY_LIMIT_MB = 500;

	private static final int TIME_LIMIT_SECONDS = 5;

	private static final CalculationLimits LIMITS = new CalculationLimits(MEMORY_LIMIT_MB, TIME_LIMIT_SECONDS);

	private static final String LARGE_COMPARISON = "{#large_1.rs.body.$} == 1";

	/** It compares each of the 20 million characters with 200 parts of the pattern, which needs much more than 1 second. */
	private static final String LARGE_SEARCH = "{#large_1.rs.body.$} matches '[ab]*a[ab]{200}'";

	private static final List<String> CONDITIONS = List.of(
			"false && {#getUser_1.rs.body.$.email}",
			"'open'",
			"{#getUser_1.rs.body.$.email} && true");

	private static final List<String> ITEMS = List.of(
			"{#getUser_1.rs.body.$.tags}",
			"{#getUser_1.rs.body.$}");

	private static final List<String> VALUES = List.of(
			"{#getUser_1.rs.body.$.email} orElse 'none'",
			"{#getUser_1.rs.body.$.name} orElse 'none'",
			"{#getUser_1.rs.body.$.email} exists",
			"{#getUser_1.rs.body.$.tags} empty",
			"{#global.token} orElse 'none'",
			"{#global.token} exists",
			"5 == '5.0'",
			"'5' == '5.0'",
			"'5' < '10'",
			"[5] == ['5']",
			"null < 5",
			"'abc' < 5",
			"{#global.token} == 'a'",
			LARGE_COMPARISON,
			"lower('A')");

	private static final List<String> SEARCHES = List.of(
			"{#getUser_1.rs.body.$.tags} contains 'vip'",
			"{#getUser_1.rs.body.$.tags} !contains 'vip'",
			"{#getUser_1.rs.body.$} contains 'name'",
			"{#getUser_1.rs.body.$.name} like 'an*'",
			"4711 startsWith '47'",
			"'stra\u00DFe' like 'STRASSE'",
			"5 in ['5', 6]",
			"[null] contains null",
			"'abc' matches 'a.*'",
			"'abc' matches 'b'",
			"{#getUser_1.rs.body.$.email} contains 'a'",
			"true contains 'a'",
			"{#global.token} matches '.*'");

	/** A text is printed as JSON, so it has quotes, and each quote in it has a backslash. */
	private static final List<String> FUNCTIONS = List.of(
			"text([1.50, 'a'])",
			"toJson(1e3)",
			"type(null)",
			"boolean('0')",
			"number('5')",
			"number('abc')",
			"number([5])",
			"parseJson('{\"a\": [1, null]}')",
			"parseJson('{')",
			"toJson(parseJson('{\"a\":1,\"a\":2}'))",
			"toJson({#getUser_1.rs.body.$})",
			"text({#getUser_1.rs.body.$.email})");

	private static final String FUNCTION_WITH_A_SECRET = "number({#global.token})";

	private static final String USER = "{\"name\": \"Anna\", \"tags\": null}";

	private static final String LARGE_TEXT = "a".repeat(20 * MB);

	private static final String TOKEN = "Token" + UUID.randomUUID().toString().replace("-", "");

	@Test
	void eachCalculationGivesItsResultWhenTheRunHasTheValuesOfTheExample() {
		Map<String, String> conditions = print("condition", CONDITIONS,
				(expression, run) -> CalculationFixture.condition(expression, run, LIMITS));
		Map<String, String> items = print("items", ITEMS,
				(expression, run) -> CalculationFixture.items(expression, run, LIMITS));
		Map<String, String> values = print("value", VALUES,
				(expression, run) -> CalculationFixture.value(expression, run, LIMITS));

		assertAll(
				() -> assertEquals("false, questions: []", conditions.get("false && {#getUser_1.rs.body.$.email}")),
				() -> assertStart("wrong-result, position 0:", conditions.get("'open'")),
				() -> assertStart("missing-value, position 0, no-place:",
						conditions.get("{#getUser_1.rs.body.$.email} && true")),
				() -> assertEquals("[], questions: [{#getUser_1.rs.body.$.tags}]",
						items.get("{#getUser_1.rs.body.$.tags}")),
				() -> assertStart("wrong-result, position 0:", items.get("{#getUser_1.rs.body.$}")),
				() -> assertEquals("\"none\", questions: [{#getUser_1.rs.body.$.email}]",
						values.get("{#getUser_1.rs.body.$.email} orElse 'none'")),
				() -> assertEquals("\"Anna\", questions: [{#getUser_1.rs.body.$.name}]",
						values.get("{#getUser_1.rs.body.$.name} orElse 'none'")),
				() -> assertEquals("false, questions: [{#getUser_1.rs.body.$.email}]",
						values.get("{#getUser_1.rs.body.$.email} exists")),
				() -> assertEquals("true, questions: [{#getUser_1.rs.body.$.tags}]",
						values.get("{#getUser_1.rs.body.$.tags} empty")),
				() -> assertEquals("a value with the secret mark, questions: [{#global.token}]",
						values.get("{#global.token} orElse 'none'")),
				() -> assertStart("secret-not-permitted, position 16:", values.get("{#global.token} exists")),
				() -> assertEquals("true, questions: []", values.get("5 == '5.0'")),
				() -> assertEquals("false, questions: []", values.get("'5' == '5.0'")),
				() -> assertEquals("true, questions: []", values.get("'5' < '10'")),
				() -> assertEquals("true, questions: []", values.get("[5] == ['5']")),
				() -> assertStart("wrong-type, position 5:", values.get("null < 5")),
				() -> assertStart("incorrect-value, position 6:", values.get("'abc' < 5")),
				() -> assertStart("secret-not-permitted, position 16:", values.get("{#global.token} == 'a'")),
				() -> assertStart("refused:", values.get("lower('A')")),
				() -> assertTrue(values.get("lower('A')").contains("lower"), "the refusal does not name the function"),
				() -> assertFalse((conditions.toString() + items + values).contains(TOKEN), "a line has the secret"));
	}

	@Test
	void eachSearchGivesItsResultWhenTheRunHasTheValuesOfTheExample() {
		Map<String, String> searches = print("value", SEARCHES,
				(expression, run) -> CalculationFixture.value(expression, run, LIMITS));

		assertAll(
				() -> assertEquals("false, questions: [{#getUser_1.rs.body.$.tags}]",
						searches.get("{#getUser_1.rs.body.$.tags} contains 'vip'")),
				() -> assertEquals("true, questions: [{#getUser_1.rs.body.$.tags}]",
						searches.get("{#getUser_1.rs.body.$.tags} !contains 'vip'")),
				() -> assertEquals("true, questions: [{#getUser_1.rs.body.$}]",
						searches.get("{#getUser_1.rs.body.$} contains 'name'")),
				() -> assertEquals("true, questions: [{#getUser_1.rs.body.$.name}]",
						searches.get("{#getUser_1.rs.body.$.name} like 'an*'")),
				() -> assertEquals("true, questions: []", searches.get("4711 startsWith '47'")),
				() -> assertEquals("false, questions: []", searches.get("'stra\u00DFe' like 'STRASSE'")),
				() -> assertEquals("true, questions: []", searches.get("5 in ['5', 6]")),
				() -> assertEquals("true, questions: []", searches.get("[null] contains null")),
				() -> assertEquals("true, questions: []", searches.get("'abc' matches 'a.*'")),
				() -> assertEquals("false, questions: []", searches.get("'abc' matches 'b'")),
				() -> assertStart("missing-value, position 0, no-place:",
						searches.get("{#getUser_1.rs.body.$.email} contains 'a'")),
				() -> assertStart("wrong-type, position 5:", searches.get("true contains 'a'")),
				() -> assertStart("secret-not-permitted, position 16:", searches.get("{#global.token} matches '.*'")),
				() -> assertFalse(searches.toString().contains(TOKEN), "a line has the secret"));
	}

	@Test
	void eachFunctionGivesItsResultWhenTheRunHasTheValuesOfTheExample() {
		Map<String, String> functions = print("value", FUNCTIONS,
				(expression, run) -> CalculationFixture.value(expression, run, LIMITS));

		assertAll(
				() -> assertEquals("\"[1.50,\\\"a\\\"]\", questions: []", functions.get("text([1.50, 'a'])")),
				() -> assertEquals("\"1000\", questions: []", functions.get("toJson(1e3)")),
				() -> assertEquals("\"null\", questions: []", functions.get("type(null)")),
				() -> assertEquals("false, questions: []", functions.get("boolean('0')")),
				() -> assertEquals("5, questions: []", functions.get("number('5')")),
				() -> assertStart("incorrect-value, position 0:", functions.get("number('abc')")),
				() -> assertStart("wrong-type, position 0:", functions.get("number([5])")),
				() -> assertEquals("{\"a\":[1,null]}, questions: []",
						functions.get("parseJson('{\"a\": [1, null]}')")),
				() -> assertStart("incorrect-value, position 0:", functions.get("parseJson('{')")),
				() -> assertEquals("\"{\\\"a\\\":2}\", questions: []",
						functions.get("toJson(parseJson('{\"a\":1,\"a\":2}'))")),
				() -> assertEquals(
						"\"{\\\"name\\\":\\\"Anna\\\",\\\"tags\\\":null}\", questions: [{#getUser_1.rs.body.$}]",
						functions.get("toJson({#getUser_1.rs.body.$})")),
				() -> assertStart("missing-value, position 5, no-place:",
						functions.get("text({#getUser_1.rs.body.$.email})")));
	}

	/** Without the secret mark, the first content gives the number 5, and the second one gives an error of the content. */
	@Test
	void theFunctionNumberGivesTheSameErrorWhenTheContentOfTheSecretIsANumberOrNot() {
		String ofANumber = resultWithASecret("5");
		String ofALetter = resultWithASecret("x");

		assertStart("secret-not-permitted, position 0:", ofANumber);
		assertEquals(ofANumber, ofALetter);
	}

	/** The clock is that of the JVM, as in a run. */
	@Test
	void theLargeSearchGivesAboveLimitWhenTheTimeLimitIsOneSecond() {
		Map<String, String> result = print("value with 1 second", List.of(LARGE_SEARCH),
				(expression, run) -> CalculationFixture.value(expression, run, new CalculationLimits(500, 1)));

		assertStart("above-limit, position 21:", result.get(LARGE_SEARCH));
	}

	/** The limits are those of the hand test, so a change of {@link #MEMORY_LIMIT_MB} does not change this test. */
	@Test
	void theLargeComparisonGivesAboveLimitOnlyWhenTheMemoryLimitIsTooSmallForTheText() {
		Map<String, String> tooSmall = print("value with 10 MB", List.of(LARGE_COMPARISON),
				(expression, run) -> CalculationFixture.value(expression, run, new CalculationLimits(10, 5)));
		Map<String, String> sufficient = print("value with 500 MB", List.of(LARGE_COMPARISON),
				(expression, run) -> CalculationFixture.value(expression, run, new CalculationLimits(500, 5)));

		assertStart("above-limit, position 0:", tooSmall.get(LARGE_COMPARISON));
		assertEquals("false, questions: [{#large_1.rs.body.$}]", sufficient.get(LARGE_COMPARISON));
	}

	/** @return the printed text of {@link #FUNCTION_WITH_A_SECRET} in a run whose secret has this content */
	private static String resultWithASecret(String content) {
		return print("value with another secret", List.of(FUNCTION_WITH_A_SECRET),
				() -> aRun().withSecret("{#global.token}", content),
				(expression, run) -> CalculationFixture.value(expression, run, LIMITS))
			.get(FUNCTION_WITH_A_SECRET);
	}

	/** @return the printed text of each expression in the run of the example */
	private static Map<String, String> print(String field, List<String> expressions,
			BiFunction<String, RunValues, CalculationResult<?>> calculation) {
		return print(field, expressions, CalculationExampleTest::aRun, calculation);
	}

	/** @return the printed text of each expression; each expression gets a run of its own */
	private static Map<String, String> print(String field, List<String> expressions, Supplier<FakeRunValues> runs,
			BiFunction<String, RunValues, CalculationResult<?>> calculation) {
		Map<String, String> lines = new LinkedHashMap<>();
		for (String expression : expressions) {
			FakeRunValues run = runs.get();
			String result = resultOf(expression, run, calculation);
			lines.put(expression, result + ", questions: " + run.questions());
		}
		lines.forEach((expression, line) -> System.out.println(field + " " + expression + " -> " + line));
		return lines;
	}

	private static String resultOf(String expression, RunValues run,
			BiFunction<String, RunValues, CalculationResult<?>> calculation) {
		try {
			return switch (calculation.apply(expression, run)) {
				case Calculated<?>(Object value, boolean secret) ->
					secret ? "a value with the secret mark" : jsonOf(value);
				case Failed<?> failed -> nameOf(failed.error()) + ", position " + failed.position()
						+ failed.reason().map(reason -> ", " + nameOf(reason)).orElse("") + ": " + failed.message();
			};
		}
		catch (IllegalArgumentException refused) {
			return "refused: " + refused.getMessage();
		}
	}

	private static FakeRunValues aRun() {
		return new FakeRunValues().withValue("{#getUser_1.rs.body.$}", JsonFixture.valueOf(USER))
			.withValue("{#getUser_1.rs.body.$.name}", "Anna")
			.withValue("{#getUser_1.rs.body.$.tags}", null)
			.withMissing("{#getUser_1.rs.body.$.email}", MissingReason.NO_PLACE)
			.withMissing("{#getUser_1.rs.body.$.email?}", MissingReason.NO_PLACE)
			.withValue("{#large_1.rs.body.$}", LARGE_TEXT)
			.withSecret("{#global.token}", TOKEN);
	}

	/** For example {@code missing-value}. */
	private static String nameOf(Enum<?> constant) {
		return constant.name().toLowerCase(Locale.ROOT).replace('_', '-');
	}

	private static void assertStart(String start, String line) {
		assertTrue(line.startsWith(start), () -> "the line starts in another way: " + line);
	}

}
