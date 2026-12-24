package io.opencelium.execution.path;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The reader checks the limits of a run also while it makes the 1 object with all headers, which can be very many, and
 * before the JSON reader copies a long text.
 */
class PathValueReaderTest {

	private static final long LIMIT = 1_000;

	private static final long MB = 1024L * 1024;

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
