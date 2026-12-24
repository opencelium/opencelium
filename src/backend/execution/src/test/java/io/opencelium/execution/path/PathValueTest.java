package io.opencelium.execution.path;

import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.LongSupplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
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
import io.opencelium.execution.path.PathValue.JsonText;
import io.opencelium.execution.path.PathValue.NoPlace;
import io.opencelium.execution.path.PathValue.NoResult;
import io.opencelium.execution.path.PathValue.NotReadable;
import io.opencelium.execution.testsupport.fake.ThreadMemory;
import io.opencelium.execution.testsupport.fixture.LargeValue;
import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static io.opencelium.execution.testsupport.assertion.JsonAssertions.assertSameDigits;
import static io.opencelium.execution.testsupport.assertion.JsonAssertions.jsonOf;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.MB;
import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A path finds a JSON value in a response:
 * <ul>
 * <li>A path that names 1 place gives the value at that place. The value keeps its JSON type, a number keeps each digit,
 * and a JSON {@code null} is the value {@code null}. The path {@code $} gives the full value.</li>
 * <li>Each other path gives a list, also with 0 values. For a list of names, an element is 1 object with these names. A
 * path with a function as a step gives no result.</li>
 * <li>A path reads a body with a JSON media type and correct JSON, also with a very long name or text. Each other body
 * is a text, and only {@code $} gives it.</li>
 * <li>A header name is not case-sensitive, a header with 2 values gives 1 text with {@code ", "} between them, and
 * {@code header.$.cookies} gives the cookies of all headers {@code Set-Cookie}.</li>
 * <li>Above a limit, a path gives no value: the size of a body with a JSON media type in MB of 1,048,576 bytes, 1,000
 * levels of the body, 1,000 digits of a number, the time, and the memory of the evaluation. The limits of the time and
 * of the memory also stop the parse of the body. Without a measure of the memory, the evaluation is above the memory
 * limit.</li>
 * <li>The memory of an evaluation counts as a whole: the parse of the body, the walk of the path and each JSON text
 * that it writes together, and also all texts of 1 answer together. All evaluations at the same time have 1 memory
 * budget. A limit above that budget is no reason for an answer without a value: the evaluation gives the memory limit
 * only when it needs more than the budget has for it.</li>
 * <li>A path in a value that is only a text finds nothing in it: {@code $} gives the text, a path that names 1 place finds
 * no place, and a wildcard gives an empty list. The size limit is the one of a body, and the time and the memory have
 * their limits too.</li>
 * <li>The wait for a free thread does not count as the time. An interrupt of the waiting thread ends the wait with a
 * {@link CancellationException}.</li>
 * </ul>
 */
class PathValueTest {

	/** The defaults of the 3 installation settings. */
	private static final PathLimits LIMITS = new PathLimits(20, 5, 1000);

	/** The threads of the evaluations as the application makes them, with the real clock and the real memory measure. */
	private static final EvaluationThreads THREADS = new EvaluationThreads();

	/** 1 body for each test of a large body, because it takes a large part of the memory of the tests. */
	private static final ReceivedResponse BODY_OF_20_MB = ResponseFixture.jsonOf20Mb();

	/** The end of the task of {@link #holdTheThread()}. */
	private final CountDownLatch release = new CountDownLatch(1);

	/** The first evaluation that waits for the thread of the executor. */
	private final CountDownLatch waiting = new CountDownLatch(1);

	/** The 1 thread of a test with its own clock or its own memory measure. The queue tells that an evaluation waits. */
	private final ExecutorService executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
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

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@ParameterizedTest(name = "{0} in {1}")
	@MethodSource("valuesAtOnePlace")
	void valueGivesTheValueWithItsJsonTypeWhenThePathNamesOnePlace(String path, String body, String expected) {
		assertEquals(expected, jsonOf(found("body." + path, json(body))));
	}

	static Stream<Arguments> valuesAtOnePlace() {
		return Stream.of(arguments("$.id", "{\"id\": 4711}", "4711"),
				arguments("$.id", "{\"id\": \"4711\"}", "\"4711\""),
				arguments("$.active", "{\"active\": true}", "true"),
				arguments("$.place", "{\"place\": {\"room\": \"A 7\"}}", "{\"room\":\"A 7\"}"),
				arguments("$.tags", "{\"tags\": [\"a\", 1, null]}", "[\"a\",1,null]"),
				arguments("$.items[1].id", "{\"items\": [{\"id\": 1}, {\"id\": 2}]}", "2"),
				arguments("$['the name']", "{\"the name\": \"Router\"}", "\"Router\""),
				arguments("$", "{\"id\": 4711}", "{\"id\":4711}"), arguments("$", "[1, 2]", "[1,2]"),
				arguments("$", "\"Router\"", "\"Router\""));
	}

	@Test
	void valueGivesAMapForAnObjectAndAListForAnArrayWhenThePlaceHasThem() {
		assertEquals(Map.of("room", "A 7", "tags", List.of("a", true)),
				found("body.$.place", json("{\"place\": {\"room\": \"A 7\", \"tags\": [\"a\", true]}}")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "1.10", "-0.5", "100", "9007199254740993", "12345678901234567890123456789",
			"0.12345678901234567890123456789", "1E+400" })
	void valueKeepsEachDigitWhenThePlaceHasANumber(String number) {
		assertSameDigits(number, found("body.$.number", json("{\"number\": " + number + "}")));
	}

	/** The first number is an integer, and the second has 1 digit before the point. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("numbersWith1000Digits")
	void valueKeepsEachDigitWhenTheNumberHas1000Digits(String description, String number) {
		assertSameDigits(number, found("body.$.number", json("{\"number\": " + number + "}")));
	}

	static Stream<Arguments> numbersWith1000Digits() {
		return Stream.of(arguments("integer", "7".repeat(1000)), arguments("decimal", "1." + "7".repeat(999)));
	}

	/**
	 * The time to read or to write a number grows with the square of its digits, and nothing can stop it. So the limit is
	 * for each number of the body, also when the path reads another value.
	 */
	@ParameterizedTest(name = "{0} digits, {1}")
	@CsvSource({ "1001, $.number", "1001, $.id", "1001, $", "1000000, $.id", "20000000, $.id" })
	@Timeout(5)
	void valueGivesTheLimitOfTheDigitsWhenANumberHasMoreThan1000Digits(int digits, String path) {
		assertAll(
				() -> assertEquals(new AboveLimit(ExceededLimit.DIGITS),
						value("body." + path, json("{\"id\": 4711, \"number\": " + "7".repeat(digits) + "}"))),
				() -> assertEquals(new AboveLimit(ExceededLimit.DIGITS),
						value("body." + path, json("{\"id\": 4711, \"number\": 0." + "7".repeat(digits) + "}"))));
	}

	@ParameterizedTest(name = "{0} in {1}")
	@CsvSource(delimiter = '|', value = { "$.room | {\"room\": null}", "$.items[0] | {\"items\": [null]}", "$ | null" })
	void valueGivesNullWhenThePlaceHasAJsonNull(String path, String body) {
		assertEquals(new Found(null), value("body." + path, json(body)));
	}

	/** The second item has the {@code id} null, which is a value, and the third has no {@code id}. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsWithAList")
	void valueGivesAListWhenThePathCanNameMoreThanOnePlace(String path, String expected) {
		String body = "{\"items\": [{\"id\": 1}, {\"id\": null}, {\"name\": \"x\"}, {\"id\": 3}]}";

		assertEquals(expected, jsonOf(found("body." + path, json(body))));
	}

	static Stream<Arguments> pathsWithAList() {
		return Stream.of(arguments("$.items[*].id", "[1,null,3]"), arguments("$..id", "[1,null,3]"),
				arguments("$.items[0:2].id", "[1,null]"), arguments("$.items[?(@.id == 3)].id", "[3]"));
	}

	/** For a list of names, an element of the list is 1 object with these names. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsWithAListOfNamesOrIndexes")
	void valueGivesAListWhenThePathHasAListOfNamesOrIndexes(String path, String expected) {
		String body = "{\"items\": [{\"id\": 1, \"name\": \"a\"}, {\"id\": 2, \"name\": \"b\"}]}";

		assertEquals(expected, jsonOf(found("body." + path, json(body))));
	}

	static Stream<Arguments> pathsWithAListOfNamesOrIndexes() {
		return Stream.of(arguments("$.items[0]['id','name']", "[{\"id\":1,\"name\":\"a\"}]"),
				arguments("$.items[*]['id','name']", "[{\"id\":1,\"name\":\"a\"},{\"id\":2,\"name\":\"b\"}]"),
				arguments("$.items[0,1].id", "[1,2]"));
	}

	@ParameterizedTest(name = "{0} in {1}")
	@CsvSource(delimiter = '|', value = { "$.items[*].id | {\"items\": []}", "$.items[*].id | {\"items\": [{}]}",
			"$.items[*].id | {}", "$..id | {}", "$.items[?(@.id == 3)] | {\"items\": [{\"id\": 1}]}",
			"$.title[*] | {\"title\": \"Router\"}", "$.id[*] | {\"id\": 4711}",
			"$.items[9]['id','name'] | {\"items\": []}", "$.title['id','name'] | {\"title\": \"Router\"}" })
	void valueGivesAnEmptyListWhenAPathThatCanNameMoreThanOnePlaceFindsNoValue(String path, String body) {
		assertEquals(List.of(), found("body." + path, json(body)));
	}

	/** The function is at the end of the path, before another step, or it reads its arguments. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$.names.length()", "$.place.keys()", "$.numbers.sum()", "$.numbers.max()", "$..id.sum()",
			"$.items.first().id", "$.items[*].id.length()", "$.concat($.names, $.title)" })
	void valueGivesNoResultWhenAStepOfThePathIsAFunction(String path) {
		String body = "{\"names\": [\"a\", \"b\"], \"place\": {\"room\": \"A 7\"}, \"numbers\": [1, 2],"
				+ " \"items\": [{\"id\": 1}], \"title\": \"Router\"}";

		assertEquals(new NoResult(), value("body." + path, json(body)));
	}

	/** Core refuses such a path at a save. The run gives no result for it too, and calls no function. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$.items[?(@.names.concat() == 'ab')].id", "$.items[?(@.names.first() == 'a')].id",
			"$.items[?(@.names.size() == 2)].id", "$.items[?($..id.sum() == 1)].id",
			"$.items[?($.w.concat($.names,$.w'[')'].v'.concat()==1)]" })
	void valueGivesNoResultWhenAFilterHasAFunctionOtherThanLength(String path) {
		String body = "{\"items\": [{\"id\": 1, \"names\": [\"a\", \"b\"]}], \"names\": [\"a\"], \"w\": {}}";

		assertEquals(new NoResult(), value("body." + path, json(body)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', value = { "$.items[?(@.names.length() == 2)].id | [1]",
			"$.items[?(@.names.length() > 0)].id | [1,2]", "$.items[?(@.text == 'sum(x)')].id | [2]" })
	void valueGivesTheElementsWhenAFilterHasTheFunctionLengthOrATextThatLooksLikeAFunction(String path, String elements) {
		String body = "{\"items\": [{\"id\": 1, \"names\": [\"a\", \"b\"]},"
				+ " {\"id\": 2, \"names\": [\"a\"], \"text\": \"sum(x)\"}]}";

		assertEquals(elements, jsonOf(found("body." + path, json(body))));
	}

	@ParameterizedTest(name = "{0} in {1}")
	@CsvSource(delimiter = '|', value = { "$.unknown | {\"id\": 1}", "$.items[9] | {\"items\": [1]}",
			"$.title.id | {\"title\": \"Router\"}", "$.title[0] | {\"title\": \"Router\"}", "$.id.x | {\"id\": 4711}",
			"$.room.id | {\"room\": null}", "$.id | \"Router\"", "$.id | 4711", "$.id | null" })
	void valueGivesNoPlaceWhenTheBodyHasNothingAtThePlace(String path, String body) {
		assertEquals(new NoPlace(), value("body." + path, json(body)));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "application/json; charset=utf-8", "application/problem+json", "Application/JSON" })
	void valueReadsTheBodyWhenItsMediaTypeIsAJsonMediaType(String contentType) {
		assertEquals(new Found("Router"),
				value("body.$.title", ResponseFixture.ofType(contentType, "{\"title\": \"Router\"}")));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("bodiesThatAreTexts")
	void valueGivesTheTextOnlyForTheFullValueWhenTheBodyIsNoJson(String contentType, String body) {
		ReceivedResponse response = ResponseFixture.ofType(contentType, body);

		assertAll(() -> assertEquals(new Found(body), value("body.$", response)),
				() -> assertEquals(new NotReadable(), value("body.$.id", response)),
				() -> assertEquals(new NotReadable(), value("body.$..id", response)));
	}

	static Stream<Arguments> bodiesThatAreTexts() {
		return Stream.of(arguments("application/xml", "<ci><id>4711</id></ci>"),
				arguments("text/plain", "{\"id\": 4711}"), arguments("application/json", "{\"id\": 4711"),
				arguments("application/json", "{\"id\": 4711} {\"id\": 4712}"),
				arguments("application/json", "Service is not available."));
	}

	@Test
	void valueReadsTheBodyWhenANameHas50001Characters() {
		String name = "n".repeat(50_001);

		assertAll(
				() -> assertEquals("[4711]",
						jsonOf(found("body.$..id", json("{\"" + name + "\": {\"id\": 4711}}")))),
				() -> assertSameDigits("4711", found("body.$.id", json("{\"" + name + "\": 1, \"id\": 4711}"))));
	}

	@Test
	void valueReadsTheBodyWhenATextHasMoreThan20MillionCharactersAndTheBodyIsInTheSizeLimit() {
		assertSameDigits("4711", found("body.$.id", BODY_OF_20_MB));
	}

	@Test
	void valueGivesTheTextWhenTheResponseHasNoHeaderContentType() {
		ReceivedResponse response = new ReceivedResponse(200, Map.of(), "{\"id\": 4711}");

		assertAll(() -> assertEquals(new Found("{\"id\": 4711}"), value("body.$", response)),
				() -> assertEquals(new NotReadable(), value("body.$.id", response)));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|',
			value = { "header.$.Location | /ci/4711", "header.$.location | /ci/4711",
					"header.$['cache-control'] | no-cache, no-store",
					"header.$.cookies | session=abc123; theme=dark", "header.$.cookies.session | abc123",
					"header.$.cookies.theme | dark" })
	void valueGivesTheHeaderAsATextWhenThePathNamesAHeaderOrACookie(String path, String expected) {
		assertEquals(new Found(expected), value(path, responseWithHeaders()));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "header.$.ETag", "header.$.cookies.unknown", "header.$.Location.id" })
	void valueGivesNoPlaceWhenTheResponseHasNoSuchHeaderOrCookie(String path) {
		assertEquals(new NoPlace(), value(path, responseWithHeaders()));
	}

	@Test
	void valueGivesEachHeaderAsATextWhenThePathNamesTheFullHeaderPart() {
		ReceivedResponse response = ResponseFixture
			.headers(Map.of("Location", List.of("/ci/4711"), "Allow", List.of("GET", "PUT")));

		assertEquals(Map.of("Location", "/ci/4711", "Allow", "GET, PUT"), found("header.$", response));
	}

	/** The engine has 1 virtual thread for each node, and the JVM measures the memory of a platform thread only. */
	@Test
	void valueGivesTheValueWhenAVirtualThreadAsks() throws Exception {
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			PathValue value = nodes.submit(() -> value("body.$..title", json("{\"title\": \"Router\"}")))
				.get(10, TimeUnit.SECONDS);

			assertEquals(new Found(List.of("Router")), value);
		}
	}

	@Test
	void valueGivesTheSizeLimitOnlyWhenTheBodyHasMoreBytesThanTheLimit() {
		PathLimits oneMb = new PathLimits(1, 5, 1000);

		assertAll(
				() -> assertSameDigits("4711", found("body.$.id", ResponseFixture.jsonOfBytes(MB), oneMb)),
				() -> assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE),
						THREADS.value(InvokerPath.parse("body.$.id"), ResponseFixture.jsonOfBytes(MB + 1), oneMb)),
				() -> assertSameDigits("4711",
						found("body.$.id", ResponseFixture.jsonOfBytes(MB + 1), new PathLimits(2, 5, 1000))));
	}

	/** The text has 600,000 characters of 2 bytes each in UTF-8. */
	@Test
	void valueGivesTheSizeLimitWhenTheBodyHasFewerCharactersAndMoreBytesThanTheLimit() {
		ReceivedResponse response = json("{\"id\": 4711, \"text\": \"" + "ü".repeat(600_000) + "\"}");

		assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE),
				THREADS.value(InvokerPath.parse("body.$.id"), response, new PathLimits(1, 5, 1000)));
	}

	@Test
	void valueGivesTheSizeLimitWhenThePathReadsTheFullBodyAboveTheLimit() {
		assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE), THREADS.value(InvokerPath.parse("body.$"),
				ResponseFixture.jsonOfBytes(MB + 1), new PathLimits(1, 5, 1000)));
	}

	/** No path reads a body without a JSON media type, so the size limit does not apply to it. */
	@Test
	void valueGivesTheTextWhenABodyWithoutAJsonMediaTypeHasMoreBytesThanTheLimit() {
		PathLimits oneMb = new PathLimits(1, 5, 1000);
		String body = "x".repeat(MB + 1);
		ReceivedResponse response = ResponseFixture.ofType("text/plain", body);

		assertAll(() -> assertEquals(new Found(body), THREADS.value(InvokerPath.parse("body.$"), response, oneMb)),
				() -> assertEquals(new NotReadable(),
						THREADS.value(InvokerPath.parse("body.$.id"), response, oneMb)));
	}

	@Test
	void valueGivesTheValueWhenTheBodyHas1000Levels() {
		assertSameDigits("4711", found("body.$.id", ResponseFixture.jsonOfLevels(1000)));
	}

	/** The read of the deeper body does not fill the stack of the thread. */
	@ParameterizedTest(name = "{0} levels")
	@ValueSource(ints = { 1001, 100_000 })
	void valueGivesTheLimitOfTheLevelsWhenTheBodyHasMoreThan1000Levels(int levels) {
		assertEquals(new AboveLimit(ExceededLimit.LEVELS),
				value("body.$.id", ResponseFixture.jsonOfLevels(levels)));
	}

	/**
	 * Each read of the clock moves it by 10 ms, so the time of the evaluation comes only from the clock of the test. The
	 * path does not end by itself. The end of the evaluation shows that the time is the limit of the run.
	 */
	@ParameterizedTest(name = "{0} seconds")
	@ValueSource(ints = { 1, 60 })
	void valueGivesTheTimeLimitWhenTheEvaluationNeedsMoreTimeThanTheLimit(int seconds) {
		AtomicLong now = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L,
				() -> now.addAndGet(Duration.ofMillis(10).toNanos()));

		PathValue value = threads.value(InvokerPath.parse("body." + ResponseFixture.ENDLESS_PATH),
				ResponseFixture.deepArrays(), new PathLimits(20, seconds, 1000));

		long elapsed = Duration.ofNanos(now.get()).toMillis();
		assertAll(() -> assertEquals(new AboveLimit(ExceededLimit.TIME), value),
				() -> assertTrue(elapsed >= seconds * 1000L && elapsed < (seconds + 1) * 1000L,
						"the evaluation ended after " + elapsed + " ms"));
	}

	/**
	 * Each read of the clock moves it by 10 ms. The path {@code $.id} has a short walk, so only the parse of the large
	 * body can read the clock the 500 times that make 5 seconds.
	 */
	@Test
	void valueGivesTheTimeLimitWhenTheParseOfTheBodyNeedsMoreTimeThanTheLimit() {
		AtomicLong now = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L,
				() -> now.addAndGet(Duration.ofMillis(10).toNanos()));

		assertEquals(new AboveLimit(ExceededLimit.TIME),
				threads.value(InvokerPath.parse("body.$.id"), BODY_OF_20_MB, LIMITS));
	}

	@Test
	@Timeout(20)
	void valueGivesTheTimeLimitOfTheRealClockWhenTheThreadsGetNoClock() {
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L);

		assertEquals(new AboveLimit(ExceededLimit.TIME),
				threads.value(InvokerPath.parse("body." + ResponseFixture.ENDLESS_PATH), ResponseFixture.deepArrays(),
						new PathLimits(20, 1, 1000)));
	}

	/** The clock goes 1 hour forward while the evaluation waits for the only thread. */
	@Test
	void valueGivesTheValueWhenTheWaitForAFreeThreadIsLongerThanTheTimeLimit() throws Exception {
		AtomicLong now = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L, now::get);
		holdTheThread();
		try (ExecutorService nodes = Executors.newVirtualThreadPerTaskExecutor()) {
			Future<PathValue> value = nodes.submit(
					() -> threads.value(InvokerPath.parse("body.$.title"), json("{\"title\": \"Router\"}"), LIMITS));
			try {
				assertTrue(waiting.await(10, TimeUnit.SECONDS), "the evaluation waits for the thread");
				now.addAndGet(Duration.ofHours(1).toNanos());
			}
			finally {
				// Also after a failed assertion: the close of the executor waits for the answer.
				release.countDown();
			}

			assertEquals(new Found("Router"), value.get(10, TimeUnit.SECONDS));
		}
	}

	@Test
	void valueThrowsCancellationExceptionAndKeepsTheInterruptFlagWhenTheWaitingThreadIsInterrupted()
			throws Exception {
		String credential = "Credential-" + UUID.randomUUID();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L);
		AtomicBoolean interrupted = new AtomicBoolean();
		holdTheThread();
		FutureTask<PathValue> node = new FutureTask<>(() -> {
			try {
				return threads.value(InvokerPath.parse("body.$.title"), json("{\"title\": \"" + credential + "\"}"),
						LIMITS);
			}
			finally {
				interrupted.set(Thread.currentThread().isInterrupted());
				// An answer without a wait fails the test at once, and not at the end of the wait below.
				waiting.countDown();
			}
		});

		Thread thread = Thread.ofVirtual().start(node);
		assertTrue(waiting.await(10, TimeUnit.SECONDS), "the evaluation waits for the thread, or the node has an answer");
		thread.interrupt();

		Throwable failure = assertThrows(ExecutionException.class, () -> node.get(10, TimeUnit.SECONDS)).getCause();
		assertAll(() -> assertEquals(CancellationException.class, failure.getClass()),
				() -> assertNull(failure.getCause()),
				() -> assertFalse(String.valueOf(failure.getMessage()).contains(credential), failure.getMessage()),
				() -> assertTrue(interrupted.get(), "the interrupt flag of the thread"));
	}

	/**
	 * Each read of the measure gives 2 MB more than the read before. The path {@code $.id} has a short walk, so only the
	 * parse of the large body can read the measure the 500 times that make 1,000 MB.
	 */
	@Test
	void valueGivesTheMemoryLimitWhenTheParseOfTheBodyAllocatesMoreThanTheLimit() {
		AtomicLong allocated = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> allocated.addAndGet(2L * MB));

		assertEquals(new AboveLimit(ExceededLimit.MEMORY),
				threads.value(InvokerPath.parse("body.$.id"), BODY_OF_20_MB, LIMITS));
	}

	/**
	 * Each read of the measure gives 2 MB more than the read before. The walk through 10,000 items reads it some hundred
	 * times, so it allocates much more than 128 MB and much less than 10,000 MB. The budget has the memory of both.
	 */
	@Test
	@Timeout(20)
	void valueGivesTheMemoryLimitOnlyWhenTheEvaluationAllocatesMoreThanTheLimit() {
		AtomicLong allocated = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> allocated.addAndGet(2L * MB),
				System::nanoTime, new MemoryBudget(20_000L * MB));
		InvokerPath path = InvokerPath.parse("body.$..id");
		ReceivedResponse response = ResponseFixture.jsonOfItems(10_000);

		PathValue above = threads.value(path, response, new PathLimits(20, 5, 128));
		PathValue below = threads.value(path, response, new PathLimits(20, 5, 10_000));

		assertAll(() -> assertEquals(new AboveLimit(ExceededLimit.MEMORY), above),
				() -> assertEquals(10_000,
						assertInstanceOf(List.class, assertInstanceOf(Found.class, below).value()).size()));
	}

	/** All evaluations together have 1024 MB, and the value needs 100 MB. */
	@ParameterizedTest(name = "a limit of {0} MB")
	@ValueSource(ints = { 1024, 1025, 10_000 })
	@Timeout(20)
	void jsonTextGivesTheTextWhenTheLimitIsNotBelowTheMemoryOfAllEvaluations(int limitMb) {
		assertEquals(new JsonText(LargeValue.JSON), jsonTextOfAValueThatNeeds(100L * MB, limitMb));
	}

	/** The value needs 1 byte more than the 1024 MB that all evaluations have together. So it is below both limits. */
	@ParameterizedTest(name = "a limit of {0} MB")
	@ValueSource(ints = { 1025, 10_000 })
	@Timeout(20)
	void jsonTextGivesTheMemoryLimitWhenTheValueNeedsMoreThanTheMemoryOfAllEvaluations(int limitMb) {
		assertEquals(new AboveLimit(ExceededLimit.MEMORY), jsonTextOfAValueThatNeeds(1024L * MB + 1, limitMb));
	}

	/**
	 * The evaluation allocates 100 MB in its first part and 100 MB in its last part, so each part alone is below both
	 * limits. It also counts the next step of a text before the step, which is less than 1 MB here.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("evaluationsWithTwoLargeParts")
	@Timeout(20)
	void evaluationGivesTheMemoryLimitOnlyWhenItsPartsTogetherAllocateMoreThanTheLimit(String parts,
			BiFunction<EvaluationThreads, PathLimits, PathValue> evaluation, PathValue answer) {
		MemoryOfTwoParts memory = new MemoryOfTwoParts();
		try (EvaluationThreads threads = new EvaluationThreads(memory.executor(), memory, System::nanoTime,
				new MemoryBudget(1024L * MB))) {
			assertEquals(answer, evaluation.apply(threads, new PathLimits(20, 5, 1000)));
			memory.allocateAlsoInTheLastPart();

			PathValue above = evaluation.apply(threads, new PathLimits(20, 5, 199));
			PathValue below = evaluation.apply(threads, new PathLimits(20, 5, 201));

			assertAll(() -> assertEquals(new AboveLimit(ExceededLimit.MEMORY), above),
					() -> assertEquals(answer, below));
		}
	}

	static Stream<Arguments> evaluationsWithTwoLargeParts() {
		String text = "x".repeat(200_000);
		ReceivedResponse longText = json("{\"text\":\"" + text + "\"}");
		ReceivedResponse manyItems = ResponseFixture.jsonOfItems(20_000);
		InvokerPath pathOfTheText = InvokerPath.parse("body.$.text");
		InvokerPath longWalk = InvokerPath.parse("body.$.items[?(@.id == 2)]");
		return Stream.of(
				evaluation("value: the parse and the walk",
						(threads, limits) -> threads.value(longWalk, manyItems, limits), new Found(List.of())),
				evaluation("values: the parse and the walk of 1 text",
						(threads, limits) -> threads.values(longWalk, List.of(new JsonText(manyItems.body())), limits)
							.getFirst(),
						new Found(List.of())),
				evaluation("jsonText: the parse and the text of the value",
						(threads, limits) -> threads.jsonText(pathOfTheText, longText, limits),
						new JsonText("\"" + text + "\"")),
				evaluation("jsonTextIn: the text of the request part and the text of the value",
						(threads, limits) -> threads.jsonTextIn(Map.of("text", text), pathOfTheText, limits),
						new JsonText("\"" + text + "\"")),
				evaluation("bodyText: the parse and the text of the body",
						(threads, limits) -> threads.bodyText(threads.keep(longText), limits), new JsonText(longText.body())));
	}

	/** Each read of the measure gives 20 MB more than the read before. An answer has 1 text for each round of a LOOP. */
	@Test
	@Timeout(20)
	void valuesGivesTheMemoryLimitWhenTheTextsOfOneAnswerTogetherAllocateMoreThanTheLimit() {
		AtomicLong allocated = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> allocated.addAndGet(20L * MB),
				System::nanoTime, new MemoryBudget(1024L * MB));
		InvokerPath title = InvokerPath.parse("body.$.title");
		JsonText text = new JsonText("{\"title\":\"Router\"}");

		List<PathValue> ofOneRound = threads.values(title, List.of(text), new PathLimits(20, 5, 500));
		List<PathValue> ofManyRounds = threads.values(title, Collections.nCopies(100, text),
				new PathLimits(20, 5, 500));

		assertAll(() -> assertEquals(List.of(new Found("Router")), ofOneRound),
				() -> assertTrue(ofManyRounds.contains(new AboveLimit(ExceededLimit.MEMORY)),
						"the 100 texts together are above the limit"));
	}

	@Test
	void valueGivesTheMemoryLimitWhenTheMemoryOfTheThreadCannotBeMeasured() {
		EvaluationThreads threads = new EvaluationThreads(executor, () -> -1L);

		assertEquals(new AboveLimit(ExceededLimit.MEMORY),
				threads.value(InvokerPath.parse("body.$..id"), json("{\"id\": 4711}"), LIMITS));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "Router", "", "4711", "null", "{\"id\": 4711}", " a \"b\" \\ \u00fc\n" })
	void valueInTextGivesTheTextWhenThePathIsTheRoot(String text) {
		assertEquals(new Found(text), valueInText(text, "$", LIMITS));
	}

	/** The text is the one of a JSON object, but it is a text. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$.id", "$['id']", "$[0]" })
	void valueInTextGivesNoPlaceWhenThePathNamesOnePlace(String path) {
		assertEquals(new NoPlace(), valueInText("{\"id\": 4711}", path, LIMITS));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$[*]", "$.*", "$..id" })
	void valueInTextGivesAnEmptyListWhenThePathHasAWildcard(String path) {
		assertEquals(new Found(List.of()), valueInText("{\"id\": 4711}", path, LIMITS));
	}

	/** Each character of the text has 2 bytes in UTF-8, so the text has 1 MB with half as many characters. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$", "$.id", "$[*]" })
	void valueInTextGivesTheSizeLimitOnlyWhenTheTextHasMoreBytesThanTheLimit(String path) {
		PathLimits oneMb = new PathLimits(1, 5, 1000);
		String text = "ü".repeat(MB / 2);

		assertAll(() -> assertEquals(inAnyText(text, path), valueInText(text, path, oneMb)),
				() -> assertEquals(new AboveLimit(ExceededLimit.RESPONSE_SIZE), valueInText(text + "x", path, oneMb)));
	}

	/** Each read of the clock moves it by 1 second, because the walk of a path in a text is short. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$", "$.id", "$[*]" })
	void valueInTextGivesTheTimeLimitOnlyWhenTheEvaluationNeedsMoreTimeThanTheLimit(String path) {
		AtomicLong now = new AtomicLong();
		EvaluationThreads threads = new EvaluationThreads(executor, () -> 0L,
				() -> now.addAndGet(Duration.ofSeconds(1).toNanos()));
		InvokerPath inTheText = new InvokerPath(PathSource.BODY, path);

		PathValue above = threads.valueInText("Router", inTheText, new PathLimits(20, 1, 1000));
		PathValue below = threads.valueInText("Router", inTheText, new PathLimits(20, 60, 1000));

		assertAll(() -> assertEquals(new AboveLimit(ExceededLimit.TIME), above),
				() -> assertEquals(inAnyText("Router", path), below));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$", "$.id", "$[*]" })
	void valueInTextGivesTheMemoryLimitWhenTheMemoryOfTheThreadCannotBeMeasured(String path) {
		EvaluationThreads threads = new EvaluationThreads(executor, () -> -1L);

		assertEquals(new AboveLimit(ExceededLimit.MEMORY),
				threads.valueInText("Router", new InvokerPath(PathSource.BODY, path), LIMITS));
	}

	@Test
	void toStringShowsNoValueWhenThePathFoundAValue() {
		String credential = "Credential-" + UUID.randomUUID();

		assertFalse(new Found(credential).toString().contains(credential));
	}

	/** All evaluations together have 1024 MB. */
	private PathValue jsonTextOfAValueThatNeeds(long bytes, int limitMb) {
		ThreadMemory memory = new ThreadMemory();
		EvaluationThreads threads = new EvaluationThreads(executor, memory, System::nanoTime,
				new MemoryBudget(1024L * MB));

		return threads.jsonText(new LargeValue(() -> memory.allocate(bytes)).letItEnd(),
				new PathLimits(20, 5, limitMb));
	}

	private static Arguments evaluation(String parts, BiFunction<EvaluationThreads, PathLimits, PathValue> evaluation,
			PathValue answer) {
		return arguments(parts, evaluation, answer);
	}

	/** Gives the only thread of the executor a task until {@link #release}, so each evaluation waits in the queue. */
	private void holdTheThread() {
		executor.execute(() -> {
			try {
				release.await();
			}
			catch (InterruptedException stopped) {
				Thread.currentThread().interrupt();
			}
		});
	}

	private static PathValue value(String path, ReceivedResponse response) {
		return THREADS.value(InvokerPath.parse(path), response, LIMITS);
	}

	/** @return what each of these paths gives in a text within the limits */
	private static PathValue inAnyText(String text, String path) {
		return switch (path) {
			case "$" -> new Found(text);
			case "$.id" -> new NoPlace();
			case "$[*]" -> new Found(List.of());
			default -> throw new IllegalArgumentException(path);
		};
	}

	private static PathValue valueInText(String text, String path, PathLimits limits) {
		return THREADS.valueInText(text, new InvokerPath(PathSource.BODY, path), limits);
	}

	private static Object found(String path, ReceivedResponse response) {
		return found(path, response, LIMITS);
	}

	/** @return the value that the path finds; the assertion fails when the path gives no value */
	private static Object found(String path, ReceivedResponse response, PathLimits limits) {
		return assertInstanceOf(Found.class, THREADS.value(InvokerPath.parse(path), response, limits)).value();
	}

	private static ReceivedResponse responseWithHeaders() {
		return ResponseFixture.headers(Map.of("Location", List.of("/ci/4711"), "Cache-Control",
				List.of("no-cache", "no-store"), "Set-Cookie", List.of("session=abc123; Path=/; HttpOnly", "theme=dark")));
	}

	/**
	 * A memory measure with 100 MB in the first part of an evaluation, and then also 100 MB in its last part. The first
	 * and the last part of each evaluation of the test read the measure much more than 5 times. So the 5th read is in the
	 * first part, and the 5th read before the end is in the last part. The number of all reads comes from the evaluation
	 * before.
	 */
	private static final class MemoryOfTwoParts implements LongSupplier {

		private static final long BYTES_OF_A_PART = 100L * MB;

		private static final int DISTANCE = 5;

		private final AtomicLong allocated = new AtomicLong();

		private final AtomicInteger reads = new AtomicInteger();

		private volatile int readInTheLastPart;

		/** @return 1 thread. An evaluation that starts again for more memory is a new task, and its reads start again. */
		ExecutorService executor() {
			return new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, new LinkedBlockingQueue<>()) {

				@Override
				protected void beforeExecute(Thread thread, Runnable evaluation) {
					reads.set(0);
				}

			};
		}

		/** To be called after an evaluation: the next evaluations are the same, so they have the same number of reads. */
		void allocateAlsoInTheLastPart() {
			readInTheLastPart = reads.get() - DISTANCE;
		}

		@Override
		public long getAsLong() {
			int read = reads.incrementAndGet();
			if (read == DISTANCE || read == readInTheLastPart) {
				allocated.addAndGet(BYTES_OF_A_PART);
			}
			return allocated.get();
		}

	}

}
