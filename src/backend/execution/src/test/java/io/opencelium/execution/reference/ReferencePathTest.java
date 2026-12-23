package io.opencelium.execution.reference;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A path with a function as a step is no path of a reference, because a reference names a value of its data. A function
 * in a filter is a part of the filter, and a name in quotes is a name, whatever characters it has.
 * <p>
 * The order of the paths: first the text, and then the aliases of the indexes. It is consistent with {@code equals}, so
 * that a hash table with many paths of 1 hash code can use it.
 */
class ReferencePathTest {

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$.items.length()", "$.length()", "$..id.sum()", "$.items[*].id.max()", "$.items.index(0)",
			"$.concat($.a, $.b)", "$['items']length()", "$.items.first().id", "$..items.first().id",
			"$.result[{#loop_1.index}].keys()" })
	void readGivesNoPathWhenAStepIsAFunction(String text) {
		assertEquals(Optional.empty(), ReferencePath.read(text));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "$['length()']", "$.items['first()'].id", "$.length", "$.items[?(@.tags.length() == 2)].id",
			"$.items[?(@.name == 'length()')]" })
	void readGivesThePathWhenAFunctionIsInAFilterOrInAName(String text) {
		assertEquals(Optional.of(path(text)), ReferencePath.read(text));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsInTheirOrder")
	void compareToGivesTheOrderInBothDirectionsWhenThePathsAreDifferent(String difference, ReferencePath first,
			ReferencePath second) {
		assertAll(() -> assertTrue(first.compareTo(second) < 0, "the first path is before the second one"),
				() -> assertTrue(second.compareTo(first) > 0, "the second path is after the first one"));
	}

	/** The texts of the second row have 1 hash code. The text decides before the aliases, as the last row shows. */
	static Stream<Arguments> pathsInTheirOrder() {
		return Stream.of(arguments("the text", path("$.max"), path("$.min")),
				arguments("the text with 1 hash code", path("$.Aa"), path("$.BB")),
				arguments("a longer text", path("$.max"), path("$.max.unit")),
				arguments("the alias", path("$[{#a.index}]", "a"), path("$[{#a.index}]", "b")),
				arguments("the second alias", path("$.a", "a", "a"), path("$.a", "a", "b")),
				arguments("one more alias", path("$.a", "a"), path("$.a", "a", "a")),
				arguments("the text before the alias", path("$.a", "b"), path("$.b", "a")));
	}

	@Test
	void compareToGivesZeroWhenThePathsAreEqual() {
		ReferencePath path = path("$.a[{#loop_1.index}]", "loop_1");
		ReferencePath same = path("$.a[{#loop_1.index}]", "loop_1");

		assertAll(() -> assertEquals(path, same), () -> assertEquals(0, path.compareTo(same)));
	}

	private static ReferencePath path(String text, String... indexLoops) {
		return new ReferencePath(text, List.of(indexLoops));
	}

}
