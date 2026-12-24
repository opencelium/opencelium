package io.opencelium.execution.path;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The reader checks the limits of a run also while it makes the 1 object with all headers, which can be very many. */
class PathValueReaderTest {

	private static final long LIMIT = 1_000;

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

}
