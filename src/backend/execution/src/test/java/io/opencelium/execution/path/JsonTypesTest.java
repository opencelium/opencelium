package io.opencelium.execution.path;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.execution.testsupport.fixture.ResponseFixture;

import static io.opencelium.execution.testsupport.fixture.ResponseFixture.json;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class JsonTypesTest {

	private static final InvokerPath FULL_BODY = InvokerPath.parse("body.$");

	private static final InvokerPath ID = InvokerPath.parse("body.$.id");

	private static final EvaluationThreads THREADS = new EvaluationThreads();

	@AfterAll
	static void closeTheThreads() {
		THREADS.close();
	}

	@Test
	void typesGivesOneTypeForEachPathInTheOrderOfThePathsWhenTheBodyIsJson() {
		ReceivedResponse body = json(
				"{\"text\": \"\", \"number\": 1.5, \"yes\": true, \"object\": {}, \"array\": [], \"null\": null}");
		List<InvokerPath> paths = Stream.of("$.array", "$.absent", "$.text", "$.number", "$.yes", "$.object", "$.null",
				"$.text", "$.text.absent", "$")
			.map(path -> new InvokerPath(PathSource.BODY, path))
			.toList();

		assertEquals(
				Optional.of(List.of(JsonType.ARRAY, JsonType.NULL, JsonType.TEXT, JsonType.NUMBER, JsonType.BOOLEAN,
						JsonType.OBJECT, JsonType.NULL, JsonType.TEXT, JsonType.NULL, JsonType.OBJECT)),
				THREADS.types(paths, body, limitsOf(1, 1000)));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("bodiesWithoutJson")
	void typesGivesTheTypeOfTheFullBodyAndNoOtherWhenTheBodyIsNoJson(String description, ReceivedResponse body,
			JsonType ofTheFullBody) {
		assertEquals(Optional.of(List.of(ofTheFullBody, JsonType.NULL)),
				THREADS.types(List.of(FULL_BODY, ID), body, limitsOf(1, 1000)));
	}

	static Stream<Arguments> bodiesWithoutJson() {
		return Stream.of(arguments("a text", ResponseFixture.ofType("text/plain", "{\"id\": 5}"), JsonType.TEXT),
				arguments("incorrect JSON", json("{\"id\": 5"), JsonType.TEXT),
				arguments("an empty body", json(""), JsonType.NULL),
				arguments("no body", ResponseFixture.withoutBody(), JsonType.NULL));
	}

	@Test
	void typesGivesNothingOnlyWhenTheBodyIsAboveALimit() {
		assertAll(
				() -> assertEquals(Optional.of(List.of(JsonType.NUMBER)),
						THREADS.types(List.of(ID), ResponseFixture.jsonOfBytes(ResponseFixture.MB), limitsOf(1, 1000))),
				() -> assertEquals(Optional.empty(),
						THREADS.types(List.of(ID), ResponseFixture.jsonOfBytes(ResponseFixture.MB + 1), limitsOf(1, 1000))),
				() -> assertEquals(Optional.of(List.of(JsonType.NUMBER)),
						THREADS.types(List.of(ID), ResponseFixture.jsonOfLevels(1000), limitsOf(1, 1000))),
				() -> assertEquals(Optional.empty(),
						THREADS.types(List.of(ID), ResponseFixture.jsonOfLevels(1001), limitsOf(1, 1000))));
	}

	/// 1 parse of the body needs more than 2 MB, so 100 parses need more than the limit of 128 MB.
	@Test
	void typesReadsTheBodyOneTimeWhenItGetsManyPaths() {
		ReceivedResponse body = ResponseFixture.jsonOfItems(20_000);
		InvokerPath items = InvokerPath.parse("body.$.items");
		PathLimits limits = limitsOf(1, 128);

		assertAll(
				() -> assertEquals(new PathValue.AboveLimit(ExceededLimit.MEMORY),
						THREADS.value(FULL_BODY, body, limitsOf(1, 2)), "1 parse with a limit of 2 MB"),
				() -> assertEquals(Optional.of(Collections.nCopies(100, JsonType.ARRAY)),
						THREADS.types(Collections.nCopies(100, items), body, limits)));
	}

	private static PathLimits limitsOf(int bodyMb, int memoryMb) {
		return new PathLimits(bodyMb, 5, memoryMb);
	}

}
