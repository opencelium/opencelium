package io.opencelium.execution.path;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.execution.path.PathValue.AboveLimit;
import io.opencelium.execution.path.PathValue.Found;
import io.opencelium.execution.path.PathValue.NotReadable;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The weak places of the path library and of the threads that a response or a path of a run can use, and the answer to
 * each of them:
 * <ul>
 * <li>A long name above many levels ends at the memory limit. A body in which many names have 1 hash code is read.</li>
 * <li>A filter compares a number, also at the start of a text, of 100 digits or less, a text of a list that looks like
 * JSON of 10,000 characters or less, one that looks like a path of 500 characters or less, and the elements of a list of
 * 10,000 elements or less. When it searches a text of the body in another one, each text has 10,000 characters or less.
 * A value above such a limit gives the limit of the comparison, and only when the filter compares it.</li>
 * <li>The library compares a text of a list without 2 quotes around it and without its escapes, so the limits are for
 * that text.</li>
 * <li>Each comparison of a large value reads the measure of the memory.</li>
 * <li>A path can name 1 place thousands of times. The comparison of 2 lists or of 2 objects has a check for each value in
 * them, and the copy of a long text and the join of the texts of a list have a check before them.</li>
 * <li>An object or an array of the body has a text form without a part of the body, because the library writes it into
 * the message of a failure and into a text for each argument of a function.</li>
 * <li>A caller does not wait for an evaluation that fails, is cancelled or never starts: it gets an exception.</li>
 * </ul>
 */
class PathValueProtectionTest {

	private static final PathLimits LIMITS = new PathLimits(20, 5, 1000);

	private static final PathValue COMPARISON = new AboveLimit(ExceededLimit.COMPARISON);

	/** The first evaluation that waits for the thread of the executor. */
	private final CountDownLatch waiting = new CountDownLatch(1);

	private final CountDownLatch release = new CountDownLatch(1);

	private final ThreadPoolExecutor executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
			new LinkedBlockingQueue<>() {

				@Override
				public boolean offer(Runnable evaluation) {
					boolean added = super.offer(evaluation);
					waiting.countDown();
					return added;
				}

			});

	@AfterEach
	void stopTheExecutor() {
		release.countDown();
		executor.shutdownNow();
	}

	/**
	 * Each read of the measure gives 2 MB more than the read before. The walk copies the long name at each of the 900
	 * levels, so it must read the measure at each level. At every 256th access it would read it some ten times only.
	 */
	@Test
	void valueGivesTheMemoryLimitWhenTheWalkGoesThroughManyLevelsBelowALongName() {
		AtomicLong allocated = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> allocated.addAndGet(2L * MB));
		String levels = "{\"a\":".repeat(900) + "1" + "}".repeat(900);

		assertAll(
				() -> assertEquals(new Found(List.of()),
						threads.value(InvokerPath.parse("body.$..id"), json("{\"name\":" + levels + "}"), LIMITS)),
				() -> assertEquals(new AboveLimit(ExceededLimit.MEMORY), threads.value(InvokerPath.parse("body.$..id"),
						json("{\"" + "n".repeat(1001) + "\":" + levels + "}"), LIMITS)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$[0][?(@ == 3)]", "$[0][?(3 == @)]", "$[?(3 in @)]", "$[?(3 nin @)]", "$[?(@ contains 3)]",
			"$[?([3] anyof @)]", "$[?(@ noneof [3])]", "$[?(@[?(3 in $[0])])]" })
	void valueGivesTheLimitOfTheComparisonWhenAFilterComparesANumberWithMoreThan100Digits(String path) {
		assertAll(() -> assertEquals(COMPARISON, value(path, json("[[" + "7".repeat(101) + "]]"))),
				() -> assertEquals(COMPARISON, value(path, json("[[-0." + "7".repeat(101) + "]]"))),
				() -> assertInstanceOf(Found.class, value(path, json("[[" + "7".repeat(100) + "]]"))),
				() -> assertInstanceOf(Found.class, value(path, json("[[-0." + "7".repeat(100) + "]]"))));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$[0][?(@ == 3)]", "$[0][?(3 == @)]", "$[?(3 in @)]", "$[?(3 nin @)]", "$[?(@ contains 3)]",
			"$[?([3] anyof @)]", "$[?(@ noneof [3])]", "$[?(@ subsetof $[0])]" })
	@Timeout(10)
	void valueGivesTheLimitOfTheComparisonWhenAFilterComparesATextWithAMillionDigits(String path) {
		String digits = "1234567890".repeat(100_000);

		assertAll(() -> assertEquals(COMPARISON, value(path, json(listOf(digits)))),
				() -> assertEquals(COMPARISON, value(path, json(listOf("-0." + digits + "E+12")))),
				() -> assertEquals(COMPARISON, value(path, json(listOf("7".repeat(101) + " pieces")))),
				() -> assertInstanceOf(Found.class, value(path, json(listOf("7".repeat(100) + " pieces")))),
				() -> assertInstanceOf(Found.class, value(path, json(listOf("No. " + digits.substring(4))))));
	}

	/** The time of a search grows with the product of the 2 lengths: 19 seconds for 1,000,000 and 500,000 characters. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$[?(@.text contains @.part)]", "$[?(@.part contains @.text)]",
			"$[?(@.text CONTAINS $[0].part)]", "$[?(@.text Contains   @.part)]", "$[?(@.text contains !@.part)]",
			"$[?(@.list contains @.part)]" })
	@Timeout(10)
	void valueGivesTheLimitOfTheComparisonWhenAPathSearchesATextOfTheBodyInALongText(String path) {
		assertAll(() -> assertEquals(COMPARISON, value(path, json(searchIn("a".repeat(10_001))))),
				() -> assertInstanceOf(Found.class, value(path, json(searchIn("a".repeat(10_000))))));
	}

	/** A search of 451 characters in a text of 20 MB takes more than 5 seconds, and no check can stop it. */
	@Test
	@Timeout(10)
	void valueGivesTheLimitOfTheComparisonWhenThePathSearchesItsOwnTextInATextOfMoreThanAMillionCharacters() {
		String path = "$[?(@.text contains '" + "a".repeat(450) + "b')]";

		assertAll(
				() -> assertEquals(new Found(List.of()),
						value(path, json("[{\"text\": \"" + "a".repeat(1_000_000) + "\"}]"))),
				() -> assertEquals(COMPARISON, value(path, json("[{\"text\": \"" + "a".repeat(1_000_001) + "\"}]"))));
	}

	/** The text to search is a part of the path, so it has less than 500 characters. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$[?(@.text contains 'b')].id", "$[?(@.list contains 'x')].id",
			"$[?(@.text contains 'b' && @.id == 1)].id", "$[?(@.contains == $[0].contains)].id" })
	void valueGivesTheElementsWhenThePathSearchesItsOwnTextInALongText(String path) {
		assertEquals("[1]", jsonOf(found(path, json(searchIn("a".repeat(999_999) + "b")))));
	}

	/** The library reads such a text of a list as JSON or as a path before it compares the list. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "'x' in @", "'x' nin @", "@ contains 'x'", "@ anyof ['x']", "@ noneof ['x']",
			"@ subsetof ['x']", "@ anyof $[0]" })
	@Timeout(10)
	void valueGivesTheLimitOfTheComparisonWhenATextOfAComparedListLooksLikeALongJsonTextOrALongPath(String filter) {
		String path = "$[?(" + filter + ")]";

		assertAll(
				() -> assertEquals(COMPARISON, value(path, json(listOf("[0." + "1".repeat(1_000_000) + "]")))),
				() -> assertEquals(COMPARISON, value(path, json(listOf(" {" + "1".repeat(9999) + "}")))),
				() -> assertEquals(COMPARISON, value(path, json(listOf("$" + ".a".repeat(250))))),
				() -> assertEquals(COMPARISON, value(path, json(listOf("  @" + "[?(@".repeat(5000))))));
	}

	/** Each read of the measure gives 2 MB more than the read before, so each text must have its own check. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$.a", "[1]" })
	void valueGivesTheMemoryLimitWhenAComparedListHasManyTextsThatLookLikeAPathOrJson(String text) {
		AtomicLong allocated = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> allocated.addAndGet(2L * MB));
		InvokerPath path = InvokerPath.parse("body.$[?(@ contains 'x')]");

		assertAll(
				() -> assertEquals(new AboveLimit(ExceededLimit.MEMORY),
						threads.value(path, json(listOf(texts(600, text))), LIMITS)),
				() -> assertEquals(new Found(List.of()), threads.value(path, json(listOf(texts(600, "a"))), LIMITS)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "anyof", "noneof", "subsetof", "SubsetOf" })
	void valueGivesTheLimitOfTheComparisonWhenAListOfAnOperatorOf2ListsHasMoreThan10000Elements(String operator) {
		String body = "[{\"long\": " + numbers(0, 10_001) + ", \"short\": [1]}]";

		assertAll(
				() -> assertEquals(COMPARISON, value("$[?(@.long " + operator + " @.short)]", json(body))),
				() -> assertEquals(COMPARISON, value("$[?(@.short " + operator + " @.long)]", json(body))),
				() -> assertEquals(COMPARISON, value("$[?(@.long " + operator + " [1])]", json(body))));
	}

	/** A comparison of 1 value with each of 7,000,000 empty texts takes 12 seconds, and no check can stop it. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "9999 in @.list", "-1 nin @.list", "@.list contains 9999" })
	@Timeout(10)
	void valueGivesTheLimitOfTheComparisonWhenAFilterSearchesAListOfMoreThan10000Elements(String filter) {
		String path = "$[?(" + filter + ")].id";
		String start = "[{\"id\": 1, \"list\": ";

		assertAll(() -> assertEquals("[1]", jsonOf(found(path, json(start + numbers(0, 10_000) + "}]")))),
				() -> assertEquals(COMPARISON, value(path, json(start + numbers(0, 10_001) + "}]"))));
	}

	/** The body has the quotes and the escapes in the text itself. Without them, the text is a number. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$[?(3 in @)]", "$[?(@ contains 3)]", "$[?([3] anyof @)]", "$[?(@ anyof [3])]" })
	@Timeout(10)
	void valueGivesTheLimitOfTheComparisonWhenATextWithQuotesOrEscapesIsANumberWithAMillionDigits(String path) {
		assertAll(Stream.of("'" + "7".repeat(1_000_000) + "'", "\\\"" + "7".repeat(1_000_000) + "\\\"",
				"\\\\u0037".repeat(1_000_000))
			.map(text -> () -> assertEquals(COMPARISON, value(path, json(listOf(text))), text.substring(0, 7))));
	}

	/** The library converts the text again for each number of the other list, also when that list is in the path. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "[1] anyof @", "[1] noneof @", "[1] subsetof @", "@ anyof [1]" })
	void valueGivesTheLimitOfTheComparisonWhenATextOfAnOperatorOf2ListsHasMoreThan100Digits(String filter) {
		String path = "$[?(" + filter + ")]";

		assertAll(() -> assertEquals(COMPARISON, value(path, json(listOf("7".repeat(101))))),
				() -> assertInstanceOf(Found.class, value(path, json(listOf("7".repeat(100))))),
				() -> assertInstanceOf(Found.class, value(path, json(listOf("x".repeat(101))))),
				() -> assertEquals(COMPARISON, value("$[?(1 in @)]", json(listOf("7".repeat(101))))));
	}

	/** The longest path with the most and the longest texts: more than 2,000,000 conversions without a check. */
	@Test
	@Timeout(10)
	void valueGivesTheValueWhenThePathComparesManyNumbersWithTheMostAndTheLongestTexts() {
		String path = "$[?([1" + ",1".repeat(230) + "] anyof @)]";

		assertEquals(new Found(List.of()), value(path, json(listOf(texts(10_000, "7".repeat(100))))));
	}

	/** 100,000,000 comparisons without an access to the body: only a check in the comparison itself sees the limit. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$[?(@.a anyof @.b)]", "$[?(@.a noneof @.b)]", "$[?(@.a subsetof @.c)]" })
	@Timeout(20)
	void valueGivesTheMemoryLimitWhenAFilterComparesEachElementOf2ListsOf10000Elements(String path) {
		AtomicLong allocated = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> allocated.addAndGet(10_000));
		String body = "[{\"a\": " + numbers(0, 10_000) + ", \"b\": " + numbers(10_000, 20_000) + ", \"c\": "
				+ numbers(0, 10_000) + "}]";

		assertEquals(new AboveLimit(ExceededLimit.MEMORY),
				threads.value(InvokerPath.parse("body." + path), json(body), LIMITS));
	}

	@ParameterizedTest(name = "{0} -> {1}")
	@CsvSource(delimiter = '|', value = { "3 in @.list | [1,2]", "@.object in @.list | [1]", "@.array in @.list | [1]",
			"@.list contains @.object | [1]", "@.array nin @.list | [2]", "@.list anyof @.others | [1]",
			"@.others subsetof @.list | [1]", "@.list noneof @.others | [2]" })
	@Timeout(10)
	void valueGivesTheElementsWhenAnElementOfAComparedListIsAnObjectOrAList(String filter, String ids) {
		String start = "\"object\": {\"a\": 1}, \"array\": [1, 2], \"others\": [{\"a\": 1}, [1, 2]], \"list\": [";
		String body = "[{\"id\": 1, " + start + "{\"a\": 1}, [1, 2], 3]}, {\"id\": 2, " + start
				+ "{\"a\": 2}, [2, 1], 3]}]";

		assertEquals(ids, jsonOf(found("$[?(" + filter + ")].id", json(body))));
	}

	/** The answer is the one of the lists and of the maps of the JVM, also for a literal of the path on the right. */
	@ParameterizedTest(name = "{0} and {1}: {2}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = { "[1,[2,{\"a\":null}]] | [1,[2,{\"a\":null}]] | true",
			"[1,2] | [2,1] | false", "[1,2] | [1,2,3] | false", "[1,2] | [1] | false", "[1] | [1.0] | false",
			"[null] | [0] | false", "[0] | [null] | false", "[] | {} | false", "[[1],[2]] | [[1],[3]] | false",
			"{\"a\":1,\"b\":[2]} | {\"b\":[2],\"a\":1} | true", "{\"a\":null} | {\"b\":null} | false",
			"{\"a\":1} | {\"a\":2} | false", "{\"a\":1} | {\"a\":1,\"b\":2} | false",
			"{\"a\":[1]} | {\"a\":{\"b\":1}} | false", "{\"a\":{\"b\":1}} | {\"a\":{\"b\":1}} | true", "{} | {} | true" })
	@Timeout(10)
	void valueGivesTheElementOnlyWhenTheListsOrTheObjectsAreEqual(String left, String right, boolean equal) {
		ReceivedResponse response = json(
				"[{\"id\": 1, \"left\": " + left + ", \"right\": " + right + ", \"list\": [0, " + right + "]}]");

		assertAll(Stream
			.of("@.left == @.right", "@.left == " + right, "@.left in @.list", "@.list contains @.left",
					"@.list anyof @.list && @.left == @.right")
			.map(filter -> () -> assertEquals(equal ? "[1]" : "[]", jsonOf(found("$[?(" + filter + ")].id", response)),
					filter)));
	}

	/**
	 * The path names 1 list or 1 object 1,024 times, and the comparisons read 1,000,000 values. Each read of the measure
	 * gives 1 MB more than the read before, so the evaluation ends only when the comparison itself has the checks.
	 */
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("comparisonsOfOnePlaceThatThePathNamesManyTimes")
	@Timeout(20)
	void valueGivesTheMemoryLimitWhenAFilterComparesOneListOrObjectManyTimes(String kind, String path, String body) {
		AtomicLong allocated = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> allocated.addAndGet(MB));

		assertEquals(new AboveLimit(ExceededLimit.MEMORY),
				threads.value(InvokerPath.parse("body." + path), json(body), LIMITS));
	}

	static Stream<Arguments> comparisonsOfOnePlaceThatThePathNamesManyTimes() {
		String object = IntStream.range(0, 1000)
			.mapToObj(name -> "\"" + name + "\": 1")
			.collect(Collectors.joining(", ", "{", "}"));
		String times = "[0,0]".repeat(10);
		String in = "$.x[?($.b in $.a" + times + ")]";
		String equal = "$.x[?($.a" + times + " == $.b" + times + ")]";
		String anyOf = "$.x[?($.a" + times + " anyof $.b)]";
		String list = numbers(0, 1000);
		String otherList = list.replace("999", "0");
		return Stream.of(arguments("lists", in, manyTimes(list, otherList)),
				arguments("lists", anyOf, manyTimes(list, "[" + otherList + "]")),
				arguments("objects", in, manyTimes(object, object.replace("\"999\": 1", "\"999\": 2"))),
				arguments("lists", equal, manyTimes(list, inArrays(list, 10))),
				arguments("objects", equal, manyTimes(object, inArrays(object, 10))));
	}

	/** The path names 1 text of 4 MB 256 times. Its copies need more than 1 GB. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$.x[?('q' in $.a[0,0][0,0][0,0][0,0][0,0][0,0][0,0][0,0])]",
			"$.x[?($..a[0,0][0,0][0,0][0,0][0,0][0,0][0,0][0,0].concat() == 'q')]" })
	@Timeout(20)
	void valueGivesTheMemoryLimitWhenAFilterCopiesOneLongTextManyTimes(String path) {
		EvaluationThreads threads = new EvaluationThreads(executor, EvaluationThreads.memoryOfCurrentThread());
		String body = "{\"x\": [1], \"a\": " + inArrays("\"" + "x".repeat(4 * MB) + "\"", 8) + "}";

		assertEquals(new AboveLimit(ExceededLimit.MEMORY),
				threads.value(InvokerPath.parse("body." + path), json(body), new PathLimits(20, 5, 128)));
	}

	/**
	 * The path names a text of 100,000 characters 256 times, or a number of 1,000 digits 16,384 times. Together the texts
	 * and the joined text need more memory than the limit. The evaluation must end before the function makes them, because
	 * it has no check.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesThatAFunctionJoinsManyTimes")
	@Timeout(20)
	void valueEndsBelowTheMemoryLimitWhenAFunctionJoinsOneValueManyTimes(String kind, String value, int arrays) {
		String path = "$.x[?($..a" + "[0,0]".repeat(arrays) + ".concat() == 'q')]";

		long allocated = allocatedUntilTheMemoryLimit(path, "{\"x\": [1], \"a\": " + inArrays(value, arrays) + "}");

		assertTrue(allocated < 128L * MB, () -> "allocated: " + allocated);
	}

	static Stream<Arguments> valuesThatAFunctionJoinsManyTimes() {
		return Stream.of(arguments("integer", "7".repeat(1000), 14), arguments("decimal", "0." + "7".repeat(999), 14),
				arguments("text with 2 bytes for each character", "\"" + "\u0416".repeat(100_000) + "\"", 8));
	}

	/**
	 * Without {@code ..}, the function reads the array of the body at each of the 256 places, and each time it joins its
	 * text of 4 MB again. The evaluation can use the memory of only 1 join above the limit.
	 */
	@Test
	@Timeout(20)
	void valueReadsTheMemoryAfterEachLongTextThatAFunctionMakes() {
		String body = "{\"x\": [1], \"a\": " + inArrays("\"" + "x".repeat(4 * MB) + "\"", 9) + "}";

		long allocated = allocatedUntilTheMemoryLimit("$.x[?($.a" + "[0,0]".repeat(8) + ".concat() == 'q')]", body);

		assertTrue(allocated < (128L + 40) * MB, () -> "allocated: " + allocated);
	}

	/** The texts of the list have 10 MB. No function joins them, so they do not count as memory of the evaluation. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', value = { "$..name | []", "$.texts[?(@ == 'x')] | []",
			"$..[?(@.codes.sum() == 3)].id | [7]" })
	@Timeout(20)
	void valueGivesTheElementsWhenThePathWalksThroughAListWithMuchText(String path, String elements) {
		EvaluationThreads threads = new EvaluationThreads(executor, EvaluationThreads.memoryOfCurrentThread());
		String text = "\"" + "t".repeat(10_000) + "\"";
		String body = "{\"texts\": " + Collections.nCopies(1000, text) + ", \"item\": [{\"id\": 7, \"codes\": [1, 2]}]}";

		PathValue value = threads.value(InvokerPath.parse("body." + path), json(body), new PathLimits(20, 5, 32));

		assertEquals(elements, jsonOf(assertInstanceOf(Found.class, value).value()));
	}

	@Test
	void valueGivesTheElementsWhenAFilterJoinsTheTextsOfAList() {
		String body = "[{\"id\": 1, \"tags\": [\"x\", 7, \"y\"]}, {\"id\": 2, \"tags\": [\"y\", \"x\"]}]";

		assertEquals("[1]", jsonOf(found("$[?(@.tags.concat() == 'xy')].id", json(body))));
	}

	/** The library asks for an index of an object, and it writes the object into the message of the failure. */
	@Test
	@Timeout(5)
	void valueGivesAnEmptyListInAShortTimeWhenAFilterAsksForAnIndexOfAnObjectWithManyLevelsAboveALongText() {
		String object = "{\"a\":".repeat(990) + "\"" + "x".repeat(8 * MB) + "\"" + "}".repeat(990);

		assertEquals(new Found(List.of()), value("$.items[?(@.o[0])]", json("{\"items\": [{\"o\": " + object + "}]}")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$", "$.object", "$.array", "$.object.inner", "$.array[1]", "$..array[*]" })
	@Timeout(10)
	void valueGivesAnObjectOrAListWithoutAPartOfTheBodyInItsTextForm(String path) {
		String marker = "Marker-" + UUID.randomUUID();
		String value = "{\"" + marker + "\": \"" + marker + "\"}";
		String body = "{\"object\": {\"inner\": " + value + "}, \"array\": [\"" + marker + "\", " + value + "]}";

		assertFalse(found(path, json(body)).toString().contains(marker));
	}

	/**
	 * The library evaluates the inner function with the full body and with each element of the outer filter, and it
	 * calculates the function again only for an object with another text form. The body has the size of an element.
	 */
	@Test
	@Timeout(10)
	void valueGivesTheElementWhenAFilterInAFilterHasAFunctionThatReadsEachElement() {
		String body = "{\"total\": 2, \"items\": [{\"id\": 1, \"n\": [{\"m\": 5}]}, {\"id\": 2, \"n\": [{\"m\": 7}]}]}";

		assertAll(Stream.of("5 | [1]", "7 | [2]").map(row -> row.split(" \\| "))
			.map(row -> () -> assertEquals(row[1],
					jsonOf(found("$.items[?(@..n[?(@..m.sum() == " + row[0] + ")].length() == 1)].id", json(body))))));
	}

	/** The library reads the 2 values 1 time and compares them for each element, without another access to the body. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("largeValues")
	void valueGivesTheMemoryLimitWhenAFilterComparesALargeValueForEachElement(String kind, String large) {
		AtomicLong allocated = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> allocated.addAndGet(2L * MB));
		InvokerPath path = InvokerPath.parse("body.$.items[?($.a == $.b)]");
		String items = "{\"items\": " + numbers(0, 600);

		assertAll(
				() -> assertEquals(new AboveLimit(ExceededLimit.MEMORY),
						threads.value(path, json(items + ", \"a\": " + large + ", \"b\": " + large + "}"), LIMITS)),
				() -> assertInstanceOf(Found.class,
						threads.value(path, json(items + ", \"a\": \"x\", \"b\": \"x\"}"), LIMITS)));
	}

	static Stream<Arguments> largeValues() {
		return Stream.of(arguments("an object", "{\"id\": 1}"), arguments("a list", "[1]"),
				arguments("a long text", "\"" + "a".repeat(10_001) + "\""));
	}

	@ParameterizedTest(name = "{0} -> {1}")
	@CsvSource(delimiter = '|', value = { "@.a anyof @.b | [1,2]", "@.a noneof @.b | [3]", "@.a subsetof @.b | [2]",
			"@.b anyof @.a | [1,2]", "@.a anyof @.a | [1,2,3]", "[7,8] anyof @.a | [1,2]", "@.a anyof [7,8] | [1,2]",
			"@.a contains 7 | [1,2]", "7 in @.b | [2,3]", "7 nin @.b | [1]", "['8'] subsetof @.a | [1]",
			"@.a anyof @.b && 7 in @.b | [2]", "@.b contains 7 && @.a noneof @.b | [3]", "@.a == @.c | [1,3]",
			"@.a size 1 | [2,3]", "@.t anyof @.a | [2]" })
	void valueGivesTheElementsWhenAFilterComparesLists(String filter, String ids) {
		String body = "[{\"id\": 1, \"a\": [7, 8], \"b\": [\"x\", null, 8], \"c\": [7, 8]},"
				+ "{\"id\": 2, \"a\": [7], \"b\": [7, 8], \"c\": [8], \"t\": [\"7\"]},"
				+ "{\"id\": 3, \"a\": [9], \"b\": [7], \"c\": [9], \"t\": [\"$.a\", \"[1]\"]}]";

		assertEquals(ids, jsonOf(found("$[?(" + filter + ")].id", json(body))));
	}

	@Test
	void valueGivesTheElementsWhenTheComparedValuesAreAtTheLimits() {
		String digits = "9".repeat(100);
		String body = "[{\"id\": 1, \"number\": " + digits + ", \"text\": \"" + digits + "\", \"list\": " + numbers(0, 10_000)
				+ ", \"texts\": [\"[" + "1".repeat(9998) + "]\", \"$" + "a".repeat(499) + "\", \"x\"]}]";

		assertAll(() -> assertEquals("[1]", jsonOf(found("$[?(@.number == @.text)].id", json(body)))),
				() -> assertEquals("[1]", jsonOf(found("$[?(@.texts contains 'x')].id", json(body)))),
				() -> assertEquals("[1]", jsonOf(found("$[?(@.list anyof [9999])].id", json(body)))));
	}

	/** Each long value of the body is above a limit of the comparison, and no filter compares it. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', value = { "$.items[?(@.id == 3)].id | [3]", "$.items[?(@.tags contains 'x')].id | [3]",
			"$.items[?(@.tags anyof ['x'])].id | [3]", "$.items[?(@.long size 4)].id | [3]",
			"$.items[?(@.long)].id | [3]", "$.items[?(@.name == 'Router')].tags[0] | [\"x\"]",
			"$.items[?(@.tags.first() == 'x')].id | [3]" })
	@Timeout(10)
	void valueGivesTheElementsWhenNoFilterComparesTheLongValues(String path, String elements) {
		String number = "1234567890".repeat(100);
		String digits = number.repeat(1000);
		String body = "{\"serial\": " + number + ", \"numbers\": " + numbers(0, 10_001)
				+ ", \"items\": [{\"id\": 3, \"name\": \"Router\", \"tags\": [\"x\"], \"long\": [" + number + ", \"" + digits
				+ "\", \"[" + digits + "]\", \"$" + "a".repeat(500) + "\"]}, {\"id\": 4, \"tags\": [\"y\"]}]}";

		assertEquals(elements, jsonOf(found(path, json(body))));
	}

	/** The library can suppress the exception, so each later check of the same path must give it again. */
	@Test
	void checkThrowsTheLimitOfTheComparisonAgainUntilTheEndOfThePath() {
		EvaluationGuard guard = new EvaluationGuard(TimeLimit.after(LIMITS.maxPathTime(), () -> 0L), () -> 0L);
		guard.startPath();
		assertThrows(PathComparisonLimitException.class, guard::endAtComparison);

		assertAll(() -> assertThrows(PathComparisonLimitException.class, guard::check),
				() -> assertThrows(PathComparisonLimitException.class, guard::checkNow),
				() -> assertTrue(guard.hasStopped()));

		guard.endPath();
		assertDoesNotThrow(guard::checkNow);
	}

	@Test
	void checkBeforeThrowsTheMemoryLimitWhenTheNextBytesAreAboveTheLimit() {
		EvaluationGuard guard = new EvaluationGuard(TimeLimit.after(LIMITS.maxPathTime(), () -> 0L), 1000, () -> 7L);
		guard.startPath();
		assertDoesNotThrow(() -> guard.checkBefore(1000));
		assertThrows(PathMemoryLimitException.class, () -> guard.checkBefore(1001));

		assertThrows(PathMemoryLimitException.class, guard::check);

		guard.endPath();
		assertDoesNotThrow(guard::checkNow);
	}

	/** The JSON reader calculates 1 hash code for {@code AB} and {@code B!}, so also for each sequence of them. */
	@Test
	void valueReadsTheBodyWhenManyNamesHaveOneHashCode() {
		String names = IntStream.range(0, 4096)
			.mapToObj(i -> "\"" + IntStream.range(0, 12)
				.mapToObj(bit -> (i >> bit & 1) == 0 ? "AB" : "B!")
				.collect(Collectors.joining()) + "\": 1")
			.collect(Collectors.joining(", "));

		assertEquals(new Found("Router"), value("$.title", json("{" + names + ", \"title\": \"Router\"}")));
	}

	/** The JVM has no number for this exponent, so the body stays a text. */
	@Test
	void valueGivesTheTextWhenTheExponentOfANumberIsTooLarge() {
		String body = "{\"id\": 4711, \"number\": 1E+99999999999}";

		assertAll(() -> assertEquals(new Found(body), value("$", json(body))),
				() -> assertEquals(new NotReadable(), value("$.id", json(body))));
	}

	/** The cookies are a text at each place, and never an object of the evaluation. */
	@Test
	void valueGivesTheCookiesAsATextWhenThePathReadsMoreThanOneHeader() {
		ReceivedResponse response = ResponseFixture.headers(Map.of("Set-Cookie", List.of("a=1; Path=/", "b=2")));
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L);

		assertAll(
				() -> assertEquals(new Found(Map.of("Set-Cookie", "a=1; Path=/, b=2", "cookies", "a=1; b=2")),
						threads.value(InvokerPath.parse("header.$"), response, LIMITS)),
				() -> assertEquals(new Found(List.of(Map.of("cookies", "a=1; b=2"))),
						threads.value(InvokerPath.parse("header.$['cookies','ETag']"), response, LIMITS)));
	}

	/**
	 * The clock stands still, so the endless path ends only because the evaluation stops with its caller. The next
	 * evaluation needs the same thread.
	 */
	@Test
	@Timeout(20)
	void valueFreesTheThreadWhenTheWaitingThreadIsInterruptedWhileThePathRuns() throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		EvaluationThreads threads = new EvaluationThreads(executor, () -> {
			started.countDown();
			return 0L;
		}, () -> 0L);
		FutureTask<PathValue> node = new FutureTask<>(
				() -> threads.value(InvokerPath.parse("body." + ResponseFixture.ENDLESS_PATH),
						ResponseFixture.deepArrays(), LIMITS));
		Thread thread = Thread.ofVirtual().start(node);
		assertTrue(started.await(10, TimeUnit.SECONDS), "the evaluation runs");

		thread.interrupt();

		assertInstanceOf(CancellationException.class,
				assertThrows(ExecutionException.class, () -> node.get(10, TimeUnit.SECONDS)).getCause());
		assertEquals(new Found("Router"),
				threads.value(InvokerPath.parse("body.$.title"), json("{\"title\": \"Router\"}"), LIMITS));
	}

	@Test
	@Timeout(20)
	void valueThrowsCancellationExceptionWhenTheThreadsCloseWhileTheEvaluationWaits() throws Exception {
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L);
		executor.execute(() -> {
			try {
				release.await();
			}
			catch (InterruptedException stopped) {
				Thread.currentThread().interrupt();
			}
		});
		FutureTask<PathValue> node = new FutureTask<>(
				() -> threads.value(InvokerPath.parse("body.$.title"), json("{\"title\": \"Router\"}"), LIMITS));
		Thread.ofVirtual().start(node);
		assertTrue(waiting.await(10, TimeUnit.SECONDS), "the evaluation waits for the thread");

		threads.close();

		assertInstanceOf(CancellationException.class,
				assertThrows(ExecutionException.class, () -> node.get(10, TimeUnit.SECONDS)).getCause());
	}

	@Test
	void valueThrowsCancellationExceptionWhenTheThreadsAreClosed() {
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L);

		threads.close();

		assertThrows(CancellationException.class,
				() -> threads.value(InvokerPath.parse("body.$.title"), json("{\"title\": \"Router\"}"), LIMITS));
	}

	/** The failure of the measure stands for any failure of an evaluation; its message holds a marker. */
	@Test
	@Timeout(20)
	void valueThrowsAnExceptionWithoutTheTextOfTheFailureWhenTheEvaluationFails() {
		String marker = "Marker-" + UUID.randomUUID();
		OutOfMemoryError error = new OutOfMemoryError();

		IllegalStateException failure = assertThrows(IllegalStateException.class,
				() -> valueWithMeasure(() -> {
					throw new UnsupportedOperationException(marker);
				}));

		assertAll(() -> assertFalse(String.valueOf(failure.getMessage()).contains(marker), failure.getMessage()),
				() -> assertNull(failure.getCause()),
				() -> assertSame(error, assertThrows(OutOfMemoryError.class, () -> valueWithMeasure(() -> {
					throw error;
				}))));
	}

	/** @return a JSON list with 1 object that has the text, also in a list, and a short text to search in it */
	private static String searchIn(String text) {
		return "[{\"id\": 1, \"text\": \"" + text + "\", \"list\": [\"x\", \"" + text
				+ "\"], \"part\": \"a\", \"contains\": 7}]";
	}

	/** @return a JSON list with 1 list, whose elements are the texts */
	private static String listOf(String... texts) {
		return Stream.of(texts).map(text -> "\"" + text + "\"").collect(Collectors.joining(",", "[[", "]]"));
	}

	/** Evaluates a path that ends at a memory limit of 128 MB, and gives the bytes that it allocated until then. */
	private long allocatedUntilTheMemoryLimit(String path, String body) {
		AtomicLong first = new AtomicLong();
		AtomicLong last = new AtomicLong();
		LongSupplier memory = EvaluationThreads.memoryOfCurrentThread();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> {
			last.set(memory.getAsLong());
			first.compareAndSet(0, last.get());
			return last.get();
		});

		assertEquals(new AboveLimit(ExceededLimit.MEMORY),
				threads.value(InvokerPath.parse("body." + path), json(body), new PathLimits(20, 5, 128)));
		return last.get() - first.get();
	}

	/** @return a JSON object with 1 value at {@code b}, and the other one at {@code a} in 10 arrays */
	private static String manyTimes(String inArrays, String value) {
		return "{\"x\": [1], \"a\": " + inArrays(inArrays, 10) + ", \"b\": " + value + "}";
	}

	/** @return the JSON value in arrays with 1 element, 1 in the other */
	private static String inArrays(String value, int arrays) {
		return "[".repeat(arrays) + value + "]".repeat(arrays);
	}

	private static String[] texts(int count, String text) {
		return Collections.nCopies(count, text).toArray(String[]::new);
	}

	private static String numbers(int from, int to) {
		return IntStream.range(from, to).mapToObj(String::valueOf).collect(Collectors.joining(",", "[", "]"));
	}

	private void valueWithMeasure(LongSupplier allocatedBytes) {
		new EvaluationThreads(executor, allocatedBytes).value(InvokerPath.parse("body.$.id"), json("{\"id\": 1}"),
				LIMITS);
	}

	private PathValue value(String path, ReceivedResponse response) {
		return new EvaluationThreads(executor, () -> 0L).value(InvokerPath.parse("body." + path), response, LIMITS);
	}

	private Object found(String path, ReceivedResponse response) {
		return assertInstanceOf(Found.class, value(path, response)).value();
	}

}
