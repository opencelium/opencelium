package io.opencelium.execution.ocel;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.CalculationResult.Failed;
import io.opencelium.execution.testsupport.fake.FakeRunValues;
import io.opencelium.execution.testsupport.fixture.JsonFixture;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.DEFAULT_LIMITS;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.prepared;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code matches} is {@code true} when the full text agrees with the pattern, and {@code !matches} gives the opposite.
 * The pattern is a regular expression of the RE2 syntax. Without its flags, capital and small letters are different, and a
 * point does not agree with a line feed. The operator also reads a number as its text, with each digit and without an
 * exponent. {@code null} agrees with no pattern.
 * <p>
 * All rounds of a LOOP use 1 prepared pattern, also at the same time.
 */
class CalculationPatternTest {

	/** The search needs more than 2 MB of the stack: each repetition that can be empty is a call in the one before it. */
	private static final String DEEP_PATTERN = "((a?){12}){1000}";

	/** The words of the limits that are not the cause when the stack is too small. */
	private static final Pattern OTHER_LIMIT = Pattern.compile("\\b(memory|time|seconds?|process)\\b",
			Pattern.CASE_INSENSITIVE);

	private static final int SMALL_STACK = 192 * 1024;

	private static final int LARGE_STACK = 32 * 1024 * 1024;

	private final FakeRunValues values = new FakeRunValues().withValue("{#getUser_1.rs.body.$.tags}", null)
		.withMissing("{#getUser_1.rs.body.$.email?}", MissingReason.NO_PLACE)
		.withMissing("{#global.none}", MissingReason.NO_VARIABLE)
		.withValue("{#global.price}", JsonFixture.valueOf("1.50"))
		.withValue("{#global.lines}", "a\nb");

	/** In the expression, 2 backslashes stand for 1 in the pattern. */
	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc'                          ; 'a.*'
			'abc'                          ; 'abc'
			'abc'                          ; '^abc$'
			'abc'                          ; '.*b.*'
			'ab'                           ; 'a|ab'
			'srv-42'                       ; 'srv-[0-9]+'
			'srv-42'                       ; 'srv-\\\\d+'
			'ABC'                          ; '(?i)abc'
			'it\\'s'                       ; 'it\\'s'
			''                             ; ''
			''                             ; 'a*'
			'\uD83D\uDE00'                 ; '.'
			4711                           ; '47\\\\d\\\\d'
			-5                             ; '-5'
			1e3                            ; '1000'
			{#global.price}                ; '1\\\\.50'
			{#global.lines}                ; '(?s)a.b'
			{#global.lines}                ; 'a\\\\nb'
			""")
	void valueGivesTrueForMatchesWhenTheFullTextAgreesWithThePattern(String text, String pattern) {
		assertAll(() -> assertCalculated("true", value(text + " matches " + pattern, values)),
				() -> assertCalculated("false", value(text + " !matches " + pattern, values)));
	}

	@ParameterizedTest(name = "{0} and {1}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			'abc'                          ; 'b'
			'abc'                          ; 'ab'
			'abc'                          ; 'bc'
			'abc'                          ; '^a'
			'abc'                          ; ''
			'abc'                          ; 'a|ab'
			'ABC'                          ; 'abc'
			'srv-42x'                      ; 'srv-[0-9]+'
			''                             ; '.'
			5                              ; '5\\\\.0'
			1e3                            ; '1e3'
			{#global.lines}                ; 'a.b'
			{#global.lines}                ; 'a'
			""")
	void valueGivesFalseForMatchesWhenOnlyAPartOrNothingAgreesWithThePattern(String text, String pattern) {
		assertDiffers(text, pattern);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "{#getUser_1.rs.body.$.tags}", "{#getUser_1.rs.body.$.email?}" })
	void valueGivesFalseForMatchesWhenTheValueIsNull(String side) {
		assertAll(() -> assertDiffers(side, "'.*'"), () -> assertDiffers(side, "''"),
				() -> assertDiffers(side, "'null'"));
	}

	/** {@code orElse} gets its values before {@code matches}, and {@code &&} and {@code ||} get them after it. */
	@Test
	void conditionUsesTheResultOfMatchesWhenAnotherPartIsAroundIt() {
		assertAll(() -> assertCalculated("true", condition("{#global.none} orElse 'abc' matches 'a.*'", values)),
				() -> assertCalculated("true", condition("'a' matches 'b' || 'a' matches 'a'", values)),
				() -> assertCalculated("false", condition("'a' matches 'b' && {#global.none} matches 'a'", values)),
				() -> assertCalculated("false", condition("!('a' matches 'a')", values)));
	}

	@Test
	void valueGivesTheResultOfEachRoundWhenTheRoundsUse1PatternAtTheSameTime() throws Exception {
		PreparedExpression expression = prepared("{#loop_1.item.$.code} matches '(a|b)*c[0-9]{3}'");
		Calculation calculation = new Calculation(() -> 0);
		String correct = "ab".repeat(500) + "c123";
		String incorrect = "ab".repeat(500) + "c12";

		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Future<CalculationResult<Object>>> rounds = IntStream.range(0, 500)
				.mapToObj(round -> nodes.submit(() -> calculation.value(expression,
						round(round % 2 == 0 ? correct : incorrect), DEFAULT_LIMITS)))
				.toList();

			for (int round = 0; round < rounds.size(); round++) {
				assertCalculated(round % 2 == 0 ? "true" : "false", rounds.get(round).get());
			}
		}
	}

	/** The clock moves only in the first round, so only its search ends before the end of the text. */
	@Test
	void valueGivesTheResultOfTheNextRoundWhenTheSearchOfARoundEndedAtTheTimeLimit() {
		PreparedExpression expression = prepared("{#loop_1.item.$.code} matches '[ab]*a[ab]{3}'");
		AtomicLong time = new AtomicLong();
		Calculation slow = new Calculation(() -> time.addAndGet(Duration.ofMillis(50).toNanos()));
		Calculation fast = new Calculation(() -> 0);
		CalculationLimits limits = new CalculationLimits(500, 1);

		assertFailed(CalculationError.ABOVE_LIMIT, 22, slow.value(expression, round("a".repeat(100_000)), limits));
		assertCalculated("true", fast.value(expression, round("babab"), limits));
		assertCalculated("false", fast.value(expression, round("bbbbb"), limits));
	}

	/**
	 * The pattern has the largest size that a save accepts. The same prepared expression gives its result on a thread with
	 * a larger stack, so only the stack is the cause of the error. That calculation is the first one, because the JVM needs
	 * a part of the stack too when it loads a class. A higher memory limit or time limit does not help, so the message
	 * names the pattern and none of these limits.
	 */
	@Test
	void valueGivesAboveLimitWhenTheStackOfTheThreadIsTooSmallForTheSearch() throws Exception {
		PreparedExpression expression = onAThreadWithAStackOf(LARGE_STACK,
				() -> prepared("true && 'aaaa' matches '" + DEEP_PATTERN + "'"));
		Calculation calculation = new Calculation(() -> 0);

		CalculationResult<Object> sufficient = onAThreadWithAStackOf(LARGE_STACK,
				() -> calculation.value(expression, values, DEFAULT_LIMITS));
		CalculationResult<Object> tooSmall = onAThreadWithAStackOf(SMALL_STACK,
				() -> calculation.value(expression, values, DEFAULT_LIMITS));

		assertCalculated("true", sufficient);
		assertFailed(CalculationError.ABOVE_LIMIT, 15, tooSmall);
		String message = assertInstanceOf(Failed.class, tooSmall).message();
		assertAll(() -> assertTrue(message.matches("\\p{Lu}.*\\."), () -> "no full sentence: " + message),
				() -> assertTrue(message.contains("pattern"), () -> "the cause is not in: " + message),
				() -> assertFalse(OTHER_LIMIT.matcher(message).find(), () -> "another limit is in: " + message),
				() -> assertFalse(message.contains("(a?)"), "the message has the text of the pattern"));
	}

	private void assertDiffers(String text, String pattern) {
		assertAll(() -> assertCalculated("false", value(text + " matches " + pattern, values)),
				() -> assertCalculated("true", value(text + " !matches " + pattern, values)));
	}

	private static FakeRunValues round(String code) {
		return new FakeRunValues().withValue("{#loop_1.item.$.code}", code);
	}

	/** An exception and an error of the JVM on the thread, for example of a full stack, end the test. */
	private static <T> T onAThreadWithAStackOf(long bytes, Callable<T> work) throws Exception {
		FutureTask<T> result = new FutureTask<>(work);
		new Thread(null, result, "stack-of-" + bytes, bytes).start();
		return result.get();
	}

}
