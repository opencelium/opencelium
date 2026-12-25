package io.opencelium.execution.ocel;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.ocel.CalculationResult.Calculated;
import io.opencelium.execution.ocel.CalculationResult.Failed;
import io.opencelium.execution.path.ExceededLimit;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.JsonFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMessageHas;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertMissing;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertText;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.prepared;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.listsInEachOther;
import static io.opencelium.execution.testsupport.fixture.JsonFixture.textOfListsInEachOther;
import static io.opencelium.execution.testsupport.fixture.LargeCalculation.valueOfMb;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrowsExactly;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A node writes a value of the run into a text, for example into a URL. The text of the value is the one that the
 * function {@code text} gives: a text stays the same, and each other value gives its JSON text without white space and
 * without an exponent. The value {@code null} has no text.
 * <p>
 * The function {@code text} refuses a value with the secret mark. This operation accepts it, and the text has the mark
 * too. The limits are those of a calculation. No part of an expression reads the value, so the position of an error is
 * 0.
 * <p>
 * The operation has 2 forms. The first one gets the value. The second one gets an expression and calculates the value
 * itself, so it also gives the errors of the expression. There, the text of {@code null} is {@code null} and no error,
 * because the node decides what it writes then.
 */
class ValueTextTest {

	private final Calculation calculation = new Calculation();

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesWithTheirTexts")
	void textGivesTheSameTextAsTheFunctionWhenAValueHasAText(String description, Object value, String text) {
		assertText(text, textOf(value));
		FakeRunValues values = new FakeRunValues().withValue("{#global.value}", value);
		assertText(text, value("text({#global.value})", values));
		assertText(text, textOf("{#global.value}", values));
	}

	/** The result is not the text of 4 characters, so the node sees that there is no value. */
	@Test
	void textOfAnExpressionIsNullWhenItsValueIsNull() {
		FakeRunValues values = new FakeRunValues().withValue("{#global.value}", null)
			.withMissing("{#global.missing?}", MissingReason.NO_PLACE);

		assertAll(() -> assertText(null, textOf("{#global.value}", values)),
				() -> assertText(null, textOf("{#global.missing?}", values)));
	}

	@Test
	void textOfAnExpressionGivesTheErrorOfTheExpressionWhenItHasNoValue() {
		FakeRunValues values = new FakeRunValues().withMissing("{#global.missing}", MissingReason.NO_PLACE)
			.withAnswer("{#global.request}", new ValueAnswer.SecretInRequest())
			.withAnswer("{#global.slow}", new ValueAnswer.AboveLimit(ExceededLimit.TIME));

		assertAll(() -> assertMissing(MissingReason.NO_PLACE, 0, textOf("{#global.missing}", values)),
				() -> assertMissing(MissingReason.NO_PLACE, 13, textOf("concat('a',  {#global.missing})", values)),
				() -> assertFailed(CalculationError.SECRET_IN_REQUEST, 0, textOf("{#global.request}", values)),
				() -> assertFailed(CalculationError.ABOVE_LIMIT, 0, textOf("{#global.slow}", values)));
	}

	@Test
	void textOfAnExpressionHasTheSecretMarkWhenItsValueHasIt() {
		String token = UUID.randomUUID().toString();
		FakeRunValues values = new FakeRunValues().withSecret("{#global.token}", token);

		Calculated<?> alone = assertInstanceOf(Calculated.class, textOf("{#global.token}", values));
		Calculated<?> joined = assertInstanceOf(Calculated.class,
				textOf("concat('Bearer ', {#global.token})", values));

		assertAll(() -> assertEquals(token, alone.value()), () -> assertTrue(alone.secret(), "the secret mark"),
				() -> assertEquals("Bearer " + token, joined.value()),
				() -> assertTrue(joined.secret(), "the secret mark"));
	}

	/** The value itself is in the limits, and only its text is above them. */
	@Test
	void textOfAnExpressionNamesTheLimitWhenANumberHasMoreThan1000Digits() {
		FakeRunValues values = new FakeRunValues().withValue("{#global.value}", new BigDecimal("1e1000"));

		assertAboveLimit("digit", textOf("{#global.value}", values));
	}

	static Stream<Arguments> valuesWithTheirTexts() {
		return Stream.of(arguments("a text", "Anna", "Anna"), arguments("an empty text", "", ""),
				arguments("a text with special characters", " \"a\"\n\\ \u00FC", " \"a\"\n\\ \u00FC"),
				arguments("a number in a text", "1e3", "1e3"), arguments("the word null in a text", "null", "null"),
				arguments("a number", 4711, "4711"), arguments("a large number", 1234567890123L, "1234567890123"),
				arguments("a number with 20 digits", new BigInteger("12345678901234567890"), "12345678901234567890"),
				arguments("a zero at the end", new BigDecimal("1.50"), "1.50"),
				arguments("an exponent", new BigDecimal("1e3"), "1000"),
				arguments("a negative exponent", new BigDecimal("-15e-10"), "-0.0000000015"),
				arguments("true", true, "true"), arguments("false", false, "false"),
				arguments("an empty list", List.of(), "[]"),
				arguments("a list", JsonFixture.valueOf("[1.50, \"a\", null, [1e3]]"), "[1.50,\"a\",null,[1000]]"),
				arguments("an object", JsonFixture.valueOf("{\"b\": \"x/\\\"y\\\"\", \"a\": {\"c\": 1E+3}}"),
						"{\"b\":\"x/\\\"y\\\"\",\"a\":{\"c\":1000}}"));
	}

	/** A text stays the same for each content, so the operation gives no error that depends on the secret. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("contentsOfASecret")
	void textHasTheSecretMarkWhenTheValueHasIt(String description, String secret) {
		CalculationResult<String> result = calculation.text(new ValueAnswer.Value(secret, true), DEFAULT_LIMITS);

		Calculated<?> calculated = assertInstanceOf(Calculated.class, result);
		assertAll(() -> assertEquals(secret, calculated.value()),
				() -> assertTrue(calculated.secret(), "the secret mark"));
	}

	static Stream<Arguments> contentsOfASecret() {
		return Stream.of(arguments("a token", "Bearer " + UUID.randomUUID()), arguments("an empty text", ""),
				arguments("a number", "5"), arguments("a list", "[1]"),
				arguments("a number with 1,001 digits", "1".repeat(1001)));
	}

	@Test
	void textGivesTheErrorOfTheFunctionWhenTheValueIsNull() {
		CalculationResult<String> result = textOf(null);

		assertFailed(CalculationError.WRONG_TYPE, 0, result);
		assertMessageHas(result, "null");
		assertFailed(CalculationError.WRONG_TYPE, 0, value("text(null)", new FakeRunValues()));
	}

	/** 1e999999999 has 1 digit in the response of an API, and its text without an exponent can fill the memory. */
	@Test
	void textNamesTheLimitOnlyWhenANumberHasMoreThan1000Digits() {
		assertAll(() -> assertText("1".repeat(1000), textOf(new BigInteger("1".repeat(1000)))),
				() -> assertText("1" + "0".repeat(999), textOf(new BigDecimal("1e999"))),
				() -> assertAboveLimit("digit", textOf(new BigInteger("1".repeat(1001)))),
				() -> assertAboveLimit("digit", textOf(new BigDecimal("1e1000"))),
				() -> assertAboveLimit("digit", textOf(new BigDecimal("1e999999999"))),
				() -> assertAboveLimit("digit", textOf(List.of(1, new BigDecimal("1e-999999999")))));
	}

	@Test
	void textNamesTheLimitOnlyWhenTheValueHasMoreThan1100Levels() {
		assertText(textOfListsInEachOther(1100), textOf(listsInEachOther(1100)));
		assertAboveLimit("level", textOf(listsInEachOther(1101)));
	}

	/** The list needs approximately 2 MB. Each of its numbers has 1,000 characters in the text, which needs 80 MB. */
	@Test
	void textNamesTheLimitOnlyWhenTheTextOfASmallValueNeedsMoreMemoryThanTheLimit() {
		List<Object> numbers = Collections.nCopies(40_000, new BigDecimal("1e999"));

		assertAboveLimit("memory", textOf(numbers, new CalculationLimits(60, 60)));
		assertInstanceOf(Calculated.class, textOf(numbers, new CalculationLimits(500, 60)));
	}

	/** Each look at the clock is 50 ms after the look before it, so 20 looks end the time of 1 second. */
	@Test
	void textNamesTheLimitWhenTheTimeEndsDuringTheWriteOfALargeValue() {
		AtomicLong time = new AtomicLong();
		Calculation slow = new Calculation(() -> time.addAndGet(Duration.ofMillis(50).toNanos()));
		ValueAnswer.Value large = new ValueAnswer.Value(List.of("a".repeat(20 * MB)), false);

		assertAboveLimit("time", slow.text(large, new CalculationLimits(500, 1)));
	}

	@Test
	void textThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenItsNodeIsCancelled() {
		Thread.currentThread().interrupt();

		try {
			assertThrowsExactly(CancellationException.class, () -> textOf("Anna"));
		}
		finally {
			// The read of the flag also deletes it, so the thread of the tests has no interrupt after this test.
			assertTrue(Thread.interrupted(), "the interrupt flag of the thread");
		}
	}

	/** An exception or a log line can show the message and the text form of a result. */
	@Test
	void noTextFormAndNoMessageShowsTheValueWhenTheOperationReadsIt() {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		CalculationResult<String> text = textOf(marker);
		CalculationResult<String> secret = calculation.text(new ValueAnswer.Value(marker, true), DEFAULT_LIMITS);
		CalculationResult<String> error = textOf(List.of(marker, new BigDecimal("8412750936e1000")));

		assertAll(() -> assertInstanceOf(Calculated.class, text), () -> assertInstanceOf(Calculated.class, secret),
				() -> assertInstanceOf(Failed.class, error),
				() -> assertFalse(text.toString().contains(marker), "the text form shows the text"),
				() -> assertFalse(secret.toString().contains(marker), "the text form shows the secret"),
				() -> assertFalse(error.toString().contains(marker), "the error shows the text"),
				() -> assertFalse(error.toString().contains("8412750936"), "the error shows the number"));
	}

	/** The value needs 40 MB, and its text needs 40 MB too. Each of them alone is in the limit of 60 MB. */
	@Test
	void textOfAnExpressionNamesTheLimitOnlyWhenTheValueAndItsTextTogetherNeedMoreMemoryThanTheLimit() {
		FakeRunValues values = new FakeRunValues().withValue("{#global.value}", valueOfMb(40));

		assertAboveLimit("memory", textOf("{#global.value}", values, new CalculationLimits(60, 60)));
		assertInstanceOf(Calculated.class, textOf("{#global.value}", values, new CalculationLimits(100, 60)));
	}

	private CalculationResult<String> textOf(String expression, RunValues values) {
		return textOf(expression, values, DEFAULT_LIMITS);
	}

	private CalculationResult<String> textOf(String expression, RunValues values, CalculationLimits limits) {
		return calculation.text(prepared(expression), values, limits);
	}

	private CalculationResult<String> textOf(Object value) {
		return textOf(value, DEFAULT_LIMITS);
	}

	private CalculationResult<String> textOf(Object value, CalculationLimits limits) {
		return calculation.text(new ValueAnswer.Value(value, false), limits);
	}

	private static void assertAboveLimit(String limit, CalculationResult<?> result) {
		assertFailed(CalculationError.ABOVE_LIMIT, 0, result);
		assertMessageHas(result, limit);
	}

}
