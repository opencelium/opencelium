package io.opencelium.core.workflow.edit;

import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The text form of a JSON Pointer (RFC 6901). Each step has a {@code /} before it. In a step, {@code ~1} is the
 * character {@code /} and {@code ~0} is the character {@code ~}. Each other character is itself.
 */
class JsonPointerTest {

	@ParameterizedTest(name = "\"{0}\"")
	@MethodSource("pointers")
	void parseGivesEachStepWithoutAnEscapeSequenceWhenTheTextIsAPointer(String text, List<String> steps) {
		assertThat(JsonPointer.parse(text)).map(JsonPointer::steps).contains(steps);
	}

	/** The first 12 are the examples of section 5 of RFC 6901. */
	static Stream<Arguments> pointers() {
		return Stream.of(arguments("", List.of()),
				arguments("/foo", List.of("foo")),
				arguments("/foo/0", List.of("foo", "0")),
				arguments("/", List.of("")),
				arguments("/a~1b", List.of("a/b")),
				arguments("/c%d", List.of("c%d")),
				arguments("/e^f", List.of("e^f")),
				arguments("/g|h", List.of("g|h")),
				arguments("/i\\j", List.of("i\\j")),
				arguments("/k\"l", List.of("k\"l")),
				arguments("/ ", List.of(" ")),
				arguments("/m~0n", List.of("m~n")),
				arguments("/~01", List.of("~1")),
				arguments("/~10", List.of("/0")),
				arguments("/~0~1~0", List.of("~/~")),
				arguments("/foo/", List.of("foo", "")),
				arguments("//foo", List.of("", "foo")),
				arguments("/foo/-", List.of("foo", "-")),
				arguments("/a%2Fb", List.of("a%2Fb")));
	}

	/** The third one is the form of a pointer in a URI, which is no pointer in a JSON text. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "foo", "foo/bar", "#/foo", " /foo", "~1foo", "/foo~", "/~", "/foo~2", "/~~1", "/~/foo",
			"/foo/~a" })
	void parseGivesNothingWhenTheTextHasNoSlashAtItsStartOrAnUnknownEscapeSequence(String text) {
		assertThat(JsonPointer.parse(text)).isEmpty();
	}

	/** A body of 5 MB has space for such a pointer. */
	@Test
	void parseGivesEachStepWhenThePointerHas1000000StepsOrOneStepOf1000000Characters() {
		assertThat(JsonPointer.parse("/a".repeat(1_000_000))).map(JsonPointer::steps)
			.hasValueSatisfying(steps -> assertThat(steps).hasSize(1_000_000).containsOnly("a"));
		assertThat(JsonPointer.parse("/" + "~1".repeat(1_000_000))).map(JsonPointer::steps)
			.contains(List.of("/".repeat(1_000_000)));
	}

}
