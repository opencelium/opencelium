package io.opencelium.execution.path;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The reader checks the limits of a run also while it makes the 1 object with all headers, which can be very many, and
 * before the JSON reader copies a long text.
 */
class PathValueReaderTest {

	private static final long LIMIT = 1_000;

	private static final long MB = 1024L * 1024;

	private static final String TICKETS = """
			{ "team": "blue", "main": "b", "result": [
			  { "id": 1, "title": "Router", "state": "open", "team": "blue", "owner": { "name": "Ann" },
			    "tags": [ { "id": "a" }, { "id": "b" } ] },
			  { "id": 2, "state": "new", "team": "red", "owner": null, "tags": [] },
			  { "id": 3, "title": "Printer", "state": "open", "team": "blue" } ] }""";

	/**
	 * The memory grows above the limit only after the start of the first part of the evaluation, which makes the object of
	 * the headers. So the walk of the path, which is the next part, uses no memory.
	 */
	@Test
	void valueNamesTheMemoryLimitWhenTheObjectOfTheHeadersNeedsMoreMemory() {
		AtomicInteger looks = new AtomicInteger();
		PathValueReader reader = new PathValueReader(LIMIT,
				new EvaluationGuard(TimeLimit.none(), LIMIT, () -> looks.getAndIncrement() == 0 ? 0 : LIMIT + 1));
		Map<String, List<String>> headers = IntStream.range(0, 1_000)
			.boxed()
			.collect(Collectors.toMap(number -> "X-" + number, number -> List.of("value")));

		PathValue answer = reader.value(InvokerPath.parse("header.$.X-1"), new ReceivedResponse(200, headers, ""));

		assertEquals(new PathValue.AboveLimit(ExceededLimit.MEMORY), answer);
	}

	/**
	 * The JSON reader has the text of 10 million characters in parts with 20 MB, and its copies need 20 MB more, or 50 MB
	 * for characters with 2 bytes.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("readsOfALongText")
	void valueStaysInTheMemoryLimitWhenTheCopiesOfALongTextAreAboveTheLimit(String description,
			Function<PathValueReader, PathValue> read) {
		long limit = 30 * MB;
		LongSupplier allocatedBytes = EvaluationThreads.memoryOfCurrentThread();
		long before = allocatedBytes.getAsLong();

		PathValue answer = read
			.apply(new PathValueReader(100 * MB, EvaluationGuard.ofAllParts(TimeLimit.none(), limit, allocatedBytes)));

		long allocated = allocatedBytes.getAsLong() - before;
		assertAll(() -> assertEquals(new PathValue.AboveLimit(ExceededLimit.MEMORY), answer),
				() -> assertTrue(allocated <= limit, allocated + " bytes"));
	}

	static Stream<Arguments> readsOfALongText() {
		return Stream.concat(readsOfALongText("1 byte", "x"), readsOfALongText("2 bytes", "\u0416"));
	}

	/** The values have the order of the elements, and an element without a value keeps its place. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			$.result[*].id                         | 1, 2, 3
			$.result[*].title                      | "Router", NoPlace, "Printer"
			$.result[*].owner                      | {"name":"Ann"}, null, NoPlace
			$.result[*].owner.name                 | "Ann", NoPlace, NoPlace
			$.result[*].tags                       | [{"id":"a"},{"id":"b"}], [], NoPlace
			$.result[*].tags[*].id                 | ["a","b"], [], []
			$.result[*].tags[0].id                 | "a", NoPlace, NoPlace
			$.result[?(@.state == 'open')].id      | 1, 3
			$.result[?(@.state == 'new')].title    | NoPlace
			$.result[?(@.state == 'closed')].id    | ``
			$.result[0:2].title                    | "Router", NoPlace
			$.result[-2:].id                       | 2, 3
			$['result'][*]['id']                   | 1, 2, 3
			$.unknown[*].id                        | ``
			""")
	void elementTextsGivesTheValueOrNoPlaceForEachElementWhenThePathHasASourceList(String path, String expected) {
		assertEquals(expected, textsOf(elementTexts(path, ResponseFixture.json(TICKETS))));
	}

	/** An evaluation of the path in 1 element alone would search the name in the element. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			$.result[?(@.team == $.team)].id       | 1, 3
			$.result[*].tags[?(@.id == $.main)].id | ["b"], [], []
			""")
	void elementTextsReadsTheFullBodyWhenAFilterHasTheRoot(String path, String expected) {
		assertEquals(expected, textsOf(elementTexts(path, ResponseFixture.json(TICKETS))));
	}

	@Test
	void elementTextsKeepsNullAndEachDigitWhenTheBodyIsTheSourceList() {
		String body = "[ { \"price\": 1.10 }, { \"price\": 12345678901234567890123 }, { \"price\": null }, 7 ]";

		assertEquals("1.10, 12345678901234567890123, null, NoPlace",
				textsOf(elementTexts("$[*].price", ResponseFixture.json(body))));
		assertEquals("{\"price\":1.10}, {\"price\":12345678901234567890123}, {\"price\":null}, 7",
				textsOf(elementTexts("$[*]", ResponseFixture.json(body))));
	}

	@Test
	void elementTextsGivesNotReadableWhenTheBodyIsNoJson() {
		assertEquals(new ElementTexts.NotReadable(),
				elementTexts("$.result[*].id", ResponseFixture.ofType("text/plain", "Router")));
	}

	@Test
	void elementTextsNamesTheLimitOfTheResponseWhenTheBodyIsTooLarge() {
		String body = "{ \"result\": [ { \"id\": \"" + "x".repeat((int) LIMIT) + "\" } ] }";

		assertEquals(new ElementTexts.AboveLimit(ExceededLimit.RESPONSE_SIZE),
				elementTexts("$.result[*].id", ResponseFixture.json(body)));
	}

	@Test
	void elementTextsNamesTheMemoryLimitWhenTheEvaluationNeedsMoreMemory() {
		AtomicLong allocated = new AtomicLong();

		ElementTexts answer = elementTexts("$.result[*].id", ResponseFixture.json(TICKETS),
				() -> allocated.addAndGet(LIMIT + 1));

		assertEquals(new ElementTexts.AboveLimit(ExceededLimit.MEMORY), answer);
	}

	private static ElementTexts elementTexts(String path, ReceivedResponse response) {
		return elementTexts(path, response, () -> 0);
	}

	private static ElementTexts elementTexts(String path, ReceivedResponse response, LongSupplier allocatedBytes) {
		KeptBody body = new KeptBody(reader -> reader.bodyOf(response), new MemoryBudget(MB).sharedValue());
		return new PathValueReader(LIMIT, new EvaluationGuard(TimeLimit.none(), LIMIT, allocatedBytes))
			.elementTexts(new InvokerPath(PathSource.BODY, path), body, null);
	}

	private static String textsOf(ElementTexts texts) {
		return assertInstanceOf(ElementTexts.OfEachElement.class, texts).values()
			.stream()
			.map(value -> value instanceof PathValue.JsonText(String text) ? text : value.getClass().getSimpleName())
			.collect(Collectors.joining(", "));
	}

	private static Stream<Arguments> readsOfALongText(String size, String character) {
		InvokerPath text = InvokerPath.parse("body.$.text");
		String json = "{\"text\":\"" + character.repeat(10_000_000) + "\"}";
		Function<PathValueReader, PathValue> body = reader -> reader.value(text, ResponseFixture.json(json));
		Function<PathValueReader, PathValue> kept = reader -> reader.values(text, List.of(new PathValue.JsonText(json)))
			.getFirst();
		return Stream.of(arguments("a body with characters of " + size, body),
				arguments("a kept text with characters of " + size, kept));
	}

}
