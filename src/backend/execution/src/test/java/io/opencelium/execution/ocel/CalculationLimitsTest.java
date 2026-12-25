package io.opencelium.execution.ocel;

import java.lang.management.ManagementFactory;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.ocel.CalculationResult.Failed;
import io.opencelium.execution.testsupport.fake.FakeRunValues;

import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertCalculated;
import static io.opencelium.execution.testsupport.assertion.CalculationAssertions.assertFailed;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.LONG_COMPARISON;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.condition;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.items;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.longComparison;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.prepared;
import static io.opencelium.execution.testsupport.fixture.CalculationFixture.value;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A run gives each calculation 2 limits, and a calculation above a limit gives an error that names this limit:
 * <ul>
 * <li>The memory limit is for all values that 1 calculation reads, for the results of its functions, and for the search
 * with a pattern. A value that it does not read does not count. The position is the start of the reference whose value
 * goes above the limit, of the function with the result, or of the operator with the pattern.</li>
 * <li>The time limit is for the work of all parts of 1 calculation. The time of the answers of the run does not count.
 * The position is the start of the operator or of the function that works at the end of the time.</li>
 * </ul>
 * The error is no missing value, so no operator hides it. The tests control the clock of a calculation where the time is
 * important.
 */
class CalculationLimitsTest {

	private static final String LARGE_TEXT = "a".repeat(20 * MB);

	/** The full text must be read to know that it is no number. */
	private static final String LARGE_DIGITS = "1".repeat(20 * MB) + "a";

	/** It needs some bytes, and its text without an exponent has 1,000 characters. */
	private static final BigDecimal NUMBER_WITH_A_LONG_TEXT = new BigDecimal("1e999");

	/** Values with this many elements give the calculation much more than 1 look at the clock. */
	private static final int MANY = 100_000;

	/** 0.1 ms in nanoseconds. */
	private static final long TIME_OF_AN_ELEMENT = 100_000;

	/** The time of the tests that move the clock themselves. It is not 0, because a real clock can have each value. */
	private final AtomicLong now = new AtomicLong(-1_000);

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#large_1.rs.body.$} == 1                       ; 0  ; false
			1 == {#large_1.rs.body.$}                       ; 5  ; false
			true && {#large_1.rs.body.$} exists             ; 8  ; true
			!({#large_1.rs.body.$} empty)                   ; 2  ; true
			({#large_1.rs.body.$} orElse 'none') exists     ; 1  ; true
			(null orElse {#large_1.rs.body.$}) exists       ; 13 ; true
			[{#large_1.rs.body.$}] empty                    ; 1  ; false
			""")
	void valueGivesAboveLimitOnlyWhenTheMemoryLimitIsTooSmallForAValue(String expression, int position, String json) {
		FakeRunValues large = new FakeRunValues().withValue("{#large_1.rs.body.$}", LARGE_TEXT);

		assertAboveMemory(position, value(expression, large, new CalculationLimits(10, 60)));
		assertCalculated(json, value(expression, large, new CalculationLimits(500, 60)));
	}

	/**
	 * Each text needs approximately 7 MB: 1 character that is not in ISO 8859-1 needs 2 bytes. The run makes a new value
	 * for each answer, so a reference that the calculation reads 2 times gives 2 values.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.first} == {#global.second}              ; 19
			{#global.first} == 1 || {#global.second} == 1    ; 24
			{#global.first} == 1 || {#global.first} == 1     ; 24
			[{#global.first}, {#global.second}] exists       ; 18
			""")
	void valueGivesAboveLimitWhenOnlyAllValuesTogetherAreAboveTheMemoryLimit(String expression, int position) {
		assertAboveMemory(position, value(expression, twoTexts(), new CalculationLimits(10, 60)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.first} == 1                             ; false
			{#global.second} == 1                            ; false
			{#global.first} != 1 || {#global.second} == 1    ; true
			{#global.first} == 1 && {#global.second} == 1    ; false
			({#global.first} orElse {#global.second}) empty  ; false
			""")
	void valueCountsOnlyTheMemoryOfTheValuesThatItReads(String expression, String json) {
		assertCalculated(json, value(expression, twoTexts(), new CalculationLimits(10, 60)));
	}

	@Test
	void valueCountsTheCharactersOfTheNameWhenAnObjectHasAFieldWithALongName() {
		FakeRunValues object = new FakeRunValues().withValue("{#global.object}", Map.of(LARGE_TEXT, 1));

		assertAboveMemory(0, value("{#global.object} exists", object, new CalculationLimits(10, 60)));
		assertCalculated("true", value("{#global.object} exists", object, new CalculationLimits(500, 60)));
	}

	/** The engine uses 1 object for many calculations, and each of them has the full limit. */
	@Test
	void valueHasTheFullMemoryLimitWhenACalculationBeforeItUsedMemory() {
		Calculation calculation = new Calculation();
		PreparedExpression expression = prepared("{#global.first} == 1");
		FakeRunValues values = twoTexts();
		CalculationLimits limits = new CalculationLimits(10, 60);

		assertCalculated("false", calculation.value(expression, values, limits));
		assertCalculated("false", calculation.value(expression, values, limits));
	}

	@Test
	void conditionAndItemsGiveAboveLimitWhenAValueIsAboveTheMemoryLimit() {
		FakeRunValues large = new FakeRunValues().withValue("{#large_1.rs.body.$}", LARGE_TEXT)
			.withValue("{#global.list}", Collections.nCopies(1000, "a".repeat(20_000)));
		CalculationLimits limits = new CalculationLimits(10, 60);

		assertAboveMemory(0, condition("{#large_1.rs.body.$} == 1", large, limits));
		assertAboveMemory(0, items("{#global.list}", large, limits));
	}

	/**
	 * Each look at the clock is 50 ms after the look before it, so 20 looks end the time of 1 second. The calculation must
	 * thus look at the clock while it reads the 20 million characters, and not only between 2 parts of the expression.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#large_1.rs.body.$} == 1               ; 21
			1 != {#large_1.rs.body.$}               ; 2
			[1] == [{#large_1.rs.body.$}]           ; 4
			{#large_1.rs.body.$} < 1                ; 21
			true && 1 >= {#large_1.rs.body.$}       ; 10
			""")
	void valueGivesAboveLimitWhenTheTimeEndsDuringTheReadOfALargeText(String expression, int position) {
		CalculationResult<Object> result = new Calculation(clockWithTimeForEachLook()).value(prepared(expression),
				withLargeDigits(), new CalculationLimits(500, 1));

		assertAboveTime(result);
		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
	}

	@Test
	void conditionAndItemsGiveAboveLimitWhenTheTimeEnds() {
		CalculationLimits limits = new CalculationLimits(500, 1);

		assertAboveTime(new Calculation(clockWithTimeForEachLook())
			.condition(prepared("{#large_1.rs.body.$} == 1"), withLargeDigits(), limits));
		assertAboveTime(new Calculation(clockWithTimeForEachLook())
			.items(prepared("[{#large_1.rs.body.$} == 1]"), withLargeDigits(), limits));
	}

	/**
	 * The work of the calculation is the read of an element of the left value: each one needs 0.1 ms, and all of them 10
	 * seconds. The clock moves only after the answer for the right value, so the time ends in the comparison and not in the
	 * count of the memory. The calculation must see the end of the time in the loop over the elements: a look after the
	 * last element is too late.
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(Form.class)
	void valueEndsTheComparisonBeforeTheLastElementWhenTheTimeEnds(Form form) {
		AtomicInteger comparedElements = new AtomicInteger();
		FakeRunValues values = new FakeRunValues();
		Runnable work = () -> {
			if (values.questions().size() == 2) {
				comparedElements.incrementAndGet();
				now.addAndGet(TIME_OF_AN_ELEMENT);
			}
		};
		values.withValue("{#global.left}", form.valueWith(work)).withValue("{#global.right}", form.valueWith(() -> {
		}));

		CalculationResult<Object> result = new Calculation(now::get)
			.value(prepared("{#global.left} == {#global.right}"), values, new CalculationLimits(500, 1));

		assertAboveTime(result);
		assertFailed(CalculationError.ABOVE_LIMIT, 15, result);
		assertEndedBeforeTheLastElement(comparedElements.get());
	}

	/** {@code exists} compares nothing, so the count of the memory is the only work with the elements. */
	@ParameterizedTest(name = "{0}")
	@EnumSource(Form.class)
	void valueEndsTheCountOfTheMemoryBeforeTheLastElementWhenTheTimeEnds(Form form) {
		AtomicInteger countedElements = new AtomicInteger();
		FakeRunValues values = new FakeRunValues().withValue("{#global.left}", form.valueWith(() -> {
			countedElements.incrementAndGet();
			now.addAndGet(TIME_OF_AN_ELEMENT);
		}));

		CalculationResult<Object> result = new Calculation(now::get).value(prepared("true && {#global.left} exists"),
				values, new CalculationLimits(500, 1));

		assertAboveTime(result);
		assertFailed(CalculationError.ABOVE_LIMIT, 8, result);
		assertEndedBeforeTheLastElement(countedElements.get());
	}

	/** Only the full text shows that it does not have the letter {@code b}. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#large_1.rs.body.$} contains 'b'                      ; 21
			true && {#large_1.rs.body.$} !contains 'b'             ; 29
			{#large_1.rs.body.$} like '*b*'                        ; 21
			['a', {#large_1.rs.body.$}] !like '*b*'                ; 28
			{#large_1.rs.body.$} matches '.*b.*'                   ; 21
			{#large_1.rs.body.$} matches '[ab]*a[ab]{200}'         ; 21
			false || {#large_1.rs.body.$} !matches '(a|b)*b(a|b)*' ; 30
			""")
	void valueGivesAboveLimitWhenTheTimeEndsDuringASearchInALargeText(String expression, int position) {
		FakeRunValues large = new FakeRunValues().withValue("{#large_1.rs.body.$}", LARGE_TEXT);

		CalculationResult<Object> result = new Calculation(clockWithTimeForEachLook()).value(prepared(expression), large,
				new CalculationLimits(500, 1));

		assertAboveTime(result);
		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
	}

	/**
	 * At each place of the large text, the first million characters agree and only the last one is different. A search
	 * without a look at the clock can need hours for it, and nothing can stop it.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#large_1.rs.body.$} contains {#global.part}           ; 21
			{#large_1.rs.body.$} like {#global.pattern}            ; 21
			""")
	void valueGivesAboveLimitWhenAlmostThePartIsAtEachPlaceOfALargeText(String expression, int position) {
		String part = "a".repeat(1_000_000) + "b";
		FakeRunValues large = new FakeRunValues().withValue("{#large_1.rs.body.$}", LARGE_TEXT)
			.withValue("{#global.part}", part)
			.withValue("{#global.pattern}", "*" + part + "*");

		CalculationResult<Object> result = assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> new Calculation(clockWithTimeForEachLook()).value(prepared(expression), large,
						new CalculationLimits(500, 1)));

		assertAboveTime(result);
		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
	}

	/**
	 * The count of the memory reads each element 1 time, and it needs no time here. Then the search reads the elements
	 * again: each one needs 0.1 ms, and all of them 10 seconds. No element agrees, so the search must see the end of the
	 * time in its loop over the elements.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.list} contains 6       ; 15
			{#global.list} contains null    ; 15
			6 in {#global.list}             ; 2
			{#global.list} like '6*'        ; 15
			""")
	void valueEndsTheSearchBeforeTheLastElementWhenTheTimeEnds(String expression, int position) {
		AtomicInteger readElements = new AtomicInteger();
		FakeRunValues values = new FakeRunValues().withValue("{#global.list}", Form.LIST.valueWith(() -> {
			if (readElements.incrementAndGet() > MANY) {
				now.addAndGet(TIME_OF_AN_ELEMENT);
			}
		}));

		CalculationResult<Object> result = new Calculation(now::get).value(prepared(expression), values,
				new CalculationLimits(500, 1));

		assertAboveTime(result);
		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
		assertEndedBeforeTheLastElement(readElements.get() - MANY);
	}

	/** A search that tries each place of the text for each {@code *} again needs billions of attempts here. */
	@Test
	void valueGivesFalseInTheTimeLimitWhenAPatternOfLikeHasManyStarsAndDoesNotAgree() {
		String expression = "{#global.text} like '*a*a*a*a*a*a*a*a*a*a*b'";
		FakeRunValues text = new FakeRunValues().withValue("{#global.text}", "a".repeat(60));

		CalculationResult<Object> result = assertTimeoutPreemptively(Duration.ofSeconds(30),
				() -> value(expression, text));

		assertCalculated("false", result);
	}

	/** The pattern can come from an API. Its stars side by side compare no character, but each of them needs time. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.text} like {#global.stars}     ; 15
			{#global.list} like {#global.stars}     ; 15
			""")
	void valueGivesAboveLimitWhenTheTimeEndsInAPatternOfLikeWithOnlyStarsSideBySide(String expression, int position) {
		FakeRunValues values = new FakeRunValues().withValue("{#global.text}", "a")
			.withValue("{#global.list}", List.of("", ""))
			.withValue("{#global.stars}", "*".repeat(1_000_000) + "b");

		CalculationResult<Object> result = new Calculation(clockWithTimeForEachLook()).value(prepared(expression), values,
				new CalculationLimits(500, 1));

		assertAboveTime(result);
		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
	}

	/**
	 * The library can need memory for each group of a pattern at each part of the pattern: approximately 85 MB here. The
	 * calculation counts the largest memory that the pattern can need, for each text. So a text of 1 character gives the
	 * error too, although its search is small.
	 */
	@Test
	void valueGivesAboveLimitOnlyWhenTheMemoryLimitIsTooSmallForTheSearchWithAPattern() {
		String expression = "true && 'a' matches '" + "()".repeat(480) + "[ab]*a([ab]{100}){200}'";

		assertAboveMemory(12, value(expression, new FakeRunValues(), new CalculationLimits(10, 60)));
		assertCalculated("false", value(expression, new FakeRunValues(), new CalculationLimits(500, 60)));
	}

	/**
	 * Each argument needs less than the limit of 60 MB, and only the result goes above it. A text needs 42 MB as an
	 * argument and in the result. The JSON list with 1 million empty objects is a text of 6 MB and a value of 85 MB. Each
	 * of the 40,000 numbers is small, but has 1,000 characters in the JSON text.
	 * <p>
	 * The object has 1 field, whose name is as long as the large text. A read that counts only its long text values does
	 * not see the memory of such a name.
	 */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			toJson({#global.text}) exists                  ; 0
			text([{#global.text}]) exists                  ; 0
			toJson({#global.numbers}) exists               ; 0
			parseJson({#global.jsonText}) exists           ; 0
			parseJson({#global.jsonName}) exists           ; 0
			true && parseJson({#global.jsonList}) exists   ; 8
			""")
	void valueGivesAboveLimitOnlyWhenTheMemoryLimitIsTooSmallForTheResultOfAFunction(String expression, int position) {
		FakeRunValues large = new FakeRunValues().withValue("{#global.text}", LARGE_TEXT)
			.withValue("{#global.numbers}", Collections.nCopies(40_000, NUMBER_WITH_A_LONG_TEXT))
			.withValue("{#global.jsonText}", "\"" + LARGE_TEXT + "\"")
			.withValue("{#global.jsonName}", "{\"" + LARGE_TEXT + "\":1}")
			.withValue("{#global.jsonList}", jsonListOf("{}", 1_000_000));

		assertAboveMemory(position, value(expression, large, new CalculationLimits(60, 60)));
		assertCalculated("true", value(expression, large, new CalculationLimits(500, 60)));
	}

	/**
	 * The full result needs 100 MB or more of the memory of the thread. The calculation counts the memory of each part
	 * before it makes the part, so it ends when the thread has used only a part of that.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "parseJson({#global.jsonList})", "toJson({#global.numbers})" })
	void valueEndsBeforeTheFullResultIsInTheMemoryWhenTheResultOfAFunctionIsAboveTheMemoryLimit(String expression) {
		FakeRunValues large = new FakeRunValues().withValue("{#global.jsonList}", jsonListOf("{}", 2_000_000))
			.withValue("{#global.numbers}", Collections.nCopies(100_000, NUMBER_WITH_A_LONG_TEXT));
		ThreadMXBean memory = (ThreadMXBean) ManagementFactory.getThreadMXBean();
		long before = memory.getCurrentThreadAllocatedBytes();

		CalculationResult<Object> result = value(expression, large, new CalculationLimits(15, 60));

		long usedMb = (memory.getCurrentThreadAllocatedBytes() - before) / MB;
		assertAboveMemory(0, result);
		assertTrue(usedMb < 60, () -> "the calculation used " + usedMb + " MB");
	}

	/** Each look at the clock is 50 ms after the look before it, so 20 looks end the time of 1 second. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			number({#large_1.rs.body.$})                   ; 0
			true && number({#large_1.rs.body.$}) == 5      ; 8
			toJson({#global.text})                         ; 0
			text([{#global.text}])                         ; 0
			parseJson({#global.jsonText})                  ; 0
			true && parseJson({#global.jsonList}) exists   ; 8
			""")
	void valueGivesAboveLimitWhenTheTimeEndsDuringTheWorkOfAFunctionWithALargeText(String expression, int position) {
		FakeRunValues large = withLargeDigits().withValue("{#global.text}", LARGE_TEXT)
			.withValue("{#global.jsonText}", "\"" + LARGE_TEXT + "\"")
			.withValue("{#global.jsonList}", jsonListOf("5", 10_000_000));

		CalculationResult<Object> result = new Calculation(clockWithTimeForEachLook()).value(prepared(expression), large,
				new CalculationLimits(500, 1));

		assertAboveTime(result);
		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
	}

	/**
	 * The count of the memory reads each element 1 time, and it needs no time here. Then the function reads the elements
	 * again for the text: each one needs 0.1 ms, and all of them 10 seconds.
	 */
	@ParameterizedTest(name = "{0}")
	@EnumSource(Form.class)
	void valueEndsTheWriteOfAJsonTextBeforeTheLastElementWhenTheTimeEnds(Form form) {
		AtomicInteger readElements = new AtomicInteger();
		FakeRunValues values = new FakeRunValues().withValue("{#global.value}", form.valueWith(() -> {
			if (readElements.incrementAndGet() > MANY) {
				now.addAndGet(TIME_OF_AN_ELEMENT);
			}
		}));

		CalculationResult<Object> result = new Calculation(now::get)
			.value(prepared("true && toJson({#global.value}) exists"), values, new CalculationLimits(500, 1));

		assertAboveTime(result);
		assertFailed(CalculationError.ABOVE_LIMIT, 8, result);
		assertEndedBeforeTheLastElement(readElements.get() - MANY);
	}

	/** The text is large, but it is not above a limit, so the search reads all of it and gives the result. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = ';', quoteCharacter = '`', textBlock = """
			{#global.text} contains 'ab'       ; true
			{#global.text} contains 'c'        ; false
			{#global.text} startsWith 'aa'     ; true
			{#global.text} endsWith 'ab'       ; true
			{#global.text} like '*AB'          ; true
			{#global.text} like 'a*c*'         ; false
			{#global.text} matches 'a*b'       ; true
			{#global.text} matches 'a*'        ; false
			""")
	void valueGivesTheResultWhenASearchReadsALargeTextInTheTimeLimit(String expression, String json) {
		FakeRunValues large = new FakeRunValues().withValue("{#global.text}", LARGE_TEXT + "b");

		assertCalculated(json, value(expression, large, new CalculationLimits(500, 60)));
	}

	/** The calculation uses the clock of the JVM, and it ends itself: nothing interrupts it. */
	@Test
	void valueGivesAboveLimitInAShortTimeWhenAComparisonNeedsMuchMoreThanItsTime() {
		CalculationResult<?> result = assertTimeoutPreemptively(Duration.ofSeconds(10),
				() -> value(LONG_COMPARISON, longComparison(), new CalculationLimits(Integer.MAX_VALUE, 1)));

		assertAboveTime(result);
	}

	/** The clock moves only when the calculation reads the slow element, 3 seconds for each read. */
	@Test
	void valueGivesAboveLimitOnlyWhenTheTimeLimitIsLowerThanTheTimeOfTheWork() {
		String expression = "{#global.slow} == {#global.fast}";

		assertAboveTime(new Calculation(now::get).value(prepared(expression), withASlowList(),
				new CalculationLimits(500, 1)));
		assertCalculated("true", new Calculation(now::get).value(prepared(expression), withASlowList(),
				new CalculationLimits(500, 60)));
	}

	/** 1 comparison has time in the limit, as the test above shows, but 30 of them need 90 seconds or more. */
	@Test
	void valueGivesAboveLimitWhenOnlyAllPartsTogetherNeedMoreThanTheTimeLimit() {
		String expression = String.join(" && ", Collections.nCopies(30, "{#global.slow} == {#global.fast}"));

		assertAboveTime(new Calculation(now::get).value(prepared(expression), withASlowList(),
				new CalculationLimits(500, 60)));
	}

	/** The run needs 1 hour for each answer, for example because it waits for the evaluation of a path. */
	@Test
	void valueDoesNotCountTheTimeOfTheAnswersWhenTheRunIsSlow() {
		FakeRunValues lists = new FakeRunValues().withValue("{#global.left}", Collections.nCopies(MANY, 5))
			.withValue("{#global.right}", Collections.nCopies(MANY, "5.0"));
		RunValues slow = question -> {
			now.addAndGet(Duration.ofHours(1).toNanos());
			return lists.answer(question);
		};

		CalculationResult<Object> result = new Calculation(now::get).value(
				prepared("{#global.left} == {#global.right} && {#global.right} == {#global.left}"), slow,
				new CalculationLimits(500, 1));

		assertCalculated("true", result);
	}

	@Test
	void messageIsASentenceThatNamesTheLimitAndShowsNoValueWhenTheCalculationGoesAboveALimit() {
		String marker = "Marker" + UUID.randomUUID().toString().replace("-", "");
		FakeRunValues large = new FakeRunValues().withValue("{#global.text}", marker + LARGE_TEXT)
			.withValue("{#global.digits}", LARGE_DIGITS + marker);

		CalculationResult<?> memory = value("{#global.text} == '" + marker + "'", large, new CalculationLimits(10, 60));
		CalculationResult<?> time = new Calculation(clockWithTimeForEachLook())
			.value(prepared("'" + marker + "' == 1 || {#global.digits} == 1"), large, new CalculationLimits(500, 1));

		assertAll(() -> assertAboveMemory(0, memory), () -> assertAboveTime(time),
				() -> assertSentenceWithout(marker, memory), () -> assertSentenceWithout(marker, time));
	}

	private static void assertAboveMemory(int position, CalculationResult<?> result) {
		assertFailed(CalculationError.ABOVE_LIMIT, position, result);
		assertNamesTheLimitOfTheCalculation(List.of("memory"), result);
	}

	/** Without the position, which depends on the part that works at the end of the time. */
	private static void assertAboveTime(CalculationResult<?> result) {
		Failed<?> failed = assertInstanceOf(Failed.class, result);
		assertFailed(CalculationError.ABOVE_LIMIT, failed.position(), result);
		assertNamesTheLimitOfTheCalculation(List.of("time", "second"), result);
	}

	/**
	 * The execution data has a limit for the memory and for the time of a path, with settings of its own. The message must
	 * not name one of these.
	 *
	 * @param words 1 of these words is sufficient to name the limit
	 */
	private static void assertNamesTheLimitOfTheCalculation(List<String> words, CalculationResult<?> result) {
		String message = messageOf(result).toLowerCase(Locale.ROOT);
		assertAll(
				() -> assertTrue(words.stream().anyMatch(message::contains),
						() -> "none of the words " + words + " is in: " + message),
				() -> assertFalse(message.contains("path"), () -> "the limit of a path is in: " + message));
	}

	/** The time ends at the element 10,000 of {@link #MANY}, so also some thousand elements after it are in the limit. */
	private static void assertEndedBeforeTheLastElement(int elements) {
		assertTrue(elements < MANY, "the calculation read all elements, although its time ended before");
	}

	private static void assertSentenceWithout(String marker, CalculationResult<?> result) {
		String message = messageOf(result);
		assertAll(() -> assertTrue(message.matches("\\p{Lu}.*\\."), () -> "no full sentence: " + message),
				() -> assertFalse(message.contains(marker), "the message has the value"),
				() -> assertFalse(result.toString().contains(marker), "the text form has the value"));
	}

	private static String messageOf(CalculationResult<?> result) {
		return assertInstanceOf(Failed.class, result).message();
	}

	private static FakeRunValues twoTexts() {
		return new FakeRunValues().withValue("{#global.first}", "\u0436".repeat(3_500_000))
			.withValue("{#global.second}", "\u0437".repeat(3_500_000));
	}

	private static FakeRunValues withLargeDigits() {
		return new FakeRunValues().withValue("{#large_1.rs.body.$}", LARGE_DIGITS);
	}

	/** @return the JSON text of a list that has the element this many times */
	private static String jsonListOf(String element, int times) {
		return "[" + (element + ",").repeat(times - 1) + element + "]";
	}

	/** @return a clock that gives a time 50 ms after the time before it at each look */
	private static LongSupplier clockWithTimeForEachLook() {
		AtomicLong time = new AtomicLong();
		return () -> time.addAndGet(Duration.ofMillis(50).toNanos());
	}

	/** @return 2 equal lists; each read of the element in the middle of the slow one moves the clock by 3 seconds */
	private FakeRunValues withASlowList() {
		List<Object> slow = new AbstractList<>() {

			@Override
			public Object get(int index) {
				if (index == MANY / 2) {
					now.addAndGet(Duration.ofSeconds(3).toNanos());
				}
				return 5;
			}

			@Override
			public int size() {
				return MANY;
			}

		};
		return new FakeRunValues().withValue("{#global.slow}", slow)
			.withValue("{#global.fast}", Collections.nCopies(MANY, 5));
	}

	/** The forms of a value with {@link #MANY} elements or fields. 2 values of 1 form are equal. */
	private enum Form {

		LIST {

			@Override
			Object valueWith(Runnable work) {
				return new AbstractList<>() {

					@Override
					public Object get(int index) {
						work.run();
						return 5;
					}

					@Override
					public int size() {
						return MANY;
					}

				};
			}

		},

		LIST_IN_A_LIST {

			@Override
			Object valueWith(Runnable work) {
				return List.of(LIST.valueWith(work));
			}

		},

		OBJECT {

			@Override
			Object valueWith(Runnable work) {
				return new ObjectWithWork(work);
			}

		};

		/** @param work the value runs it at each step to the next element or to the next field */
		abstract Object valueWith(Runnable work);

	}

	/** An object that tells the test each step through its fields. The read of 1 field by its name is no such step. */
	private static final class ObjectWithWork extends AbstractMap<String, Object> {

		private final Map<String, Object> fields = new LinkedHashMap<>();

		private final Runnable work;

		ObjectWithWork(Runnable work) {
			this.work = work;
			for (int field = 0; field < MANY; field++) {
				fields.put("field" + field, 5);
			}
		}

		@Override
		public Object get(Object name) {
			return fields.get(name);
		}

		@Override
		public boolean containsKey(Object name) {
			return fields.containsKey(name);
		}

		@Override
		public Set<Entry<String, Object>> entrySet() {
			return new AbstractSet<>() {

				@Override
				public Iterator<Entry<String, Object>> iterator() {
					Iterator<Entry<String, Object>> entries = fields.entrySet().iterator();
					return new Iterator<>() {

						@Override
						public boolean hasNext() {
							return entries.hasNext();
						}

						@Override
						public Entry<String, Object> next() {
							work.run();
							return entries.next();
						}

					};
				}

				@Override
				public int size() {
					return fields.size();
				}

			};
		}

	}

}
