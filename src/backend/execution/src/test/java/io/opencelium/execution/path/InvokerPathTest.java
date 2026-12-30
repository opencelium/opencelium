package io.opencelium.execution.path;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The path dialect of the invoker format: {@code body.$} or {@code header.$} and a JSONPath of the Jayway dialect
 * after the {@code $}, without the text {@code =~}, also in a quoted value, with 500 characters or less. A path
 * outside the dialect is refused with an {@link IllegalArgumentException} whose messages hold no part of the path, also
 * through the causes. The constructor refuses the same paths as {@link InvokerPath#parse(String)}, and a missing
 * component with a {@link NullPointerException}. A path of 500 characters with nested brackets parses, and a deep
 * nesting of brackets and a long chain are refused and do not overflow the stack.
 * <p>
 * A parsed path tells if it is a definite path: a path that names 1 place. A definite path has no wildcard, no deep
 * scan, no filter, no slice, no list of names or indexes and no function. A definite path also tells if a JSON value has
 * nothing at its place. A JSON {@code null} at the place is a value, and a path that is not definite never finds nothing.
 * <p>
 * The order of the paths is consistent with {@code equals}, so that a hash table with many paths of 1 hash code can use it.
 */
class InvokerPathTest {

	private static final int DEPTH = 10_000;

	/** The largest number of characters of a path. */
	private static final int MAX_LENGTH = 500;

	@Test
	void parseGivesTheBodyAndTheJsonPathAfterThePrefixWhenThePathStartsWithBody() {
		InvokerPath path = InvokerPath.parse("body.$..id");

		assertAll(() -> assertEquals(PathSource.BODY, path.source()), () -> assertEquals("$..id", path.jsonPath()));
	}

	@Test
	void parseGivesTheHeadersAndTheJsonPathAfterThePrefixWhenThePathStartsWithHeader() {
		InvokerPath path = InvokerPath.parse("header.$.cookies.SESSION");

		assertAll(() -> assertEquals(PathSource.HEADER, path.source()),
				() -> assertEquals("$.cookies.SESSION", path.jsonPath()));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("paths")
	void parseGivesTheSourceAndTheJsonPathWhenThePathIsInTheDialect(String text, PathSource source,
			String jsonPath) {
		InvokerPath path = InvokerPath.parse(text);

		assertAll(() -> assertEquals(source, path.source()), () -> assertEquals(jsonPath, path.jsonPath()));
	}

	static Stream<Arguments> paths() {
		return Stream.of(arguments("body.$", PathSource.BODY, "$"), arguments("header.$", PathSource.HEADER, "$"),
				arguments("header.$.cookies", PathSource.HEADER, "$.cookies"),
				arguments("header.$['Content-Type']", PathSource.HEADER, "$['Content-Type']"),
				arguments("body.$[0].a", PathSource.BODY, "$[0].a"),
				arguments("body.$[*].id", PathSource.BODY, "$[*].id"),
				arguments("body.$.a[0:2]", PathSource.BODY, "$.a[0:2]"),
				arguments("body.$['a b']", PathSource.BODY, "$['a b']"),
				arguments("body.$.items.length()", PathSource.BODY, "$.items.length()"),
				arguments("body.$[?(@.a == 'x')]", PathSource.BODY, "$[?(@.a == 'x')]"),
				arguments("body.$[?(@.a[?(@.b[?(@.c == 1)])])]", PathSource.BODY, "$[?(@.a[?(@.b[?(@.c == 1)])])]"));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "body", "body.", "body.a", "$.a", "Body.$.a", "HEADER.$.a", "response.$.a",
			"body.$a", "body.$.", "body.$..", "header.$.a.", "body.$[", "body.$..[", "body.$.a b", "body.$[?]",
			"body.$[?(@.a ==)]", " body.$.a", "body.$.a " })
	void parseThrowsIllegalArgumentExceptionWhenThePathIsOutsideTheDialect(String text) {
		assertThrows(IllegalArgumentException.class, () -> InvokerPath.parse(text));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "body.$[?(@.a =~ /x/)]", "body.$[?(@.a=~/x/)]", "body.$[?(@.a =~ /x/i)]",
			"header.$[?(@.a =~ /x/)]", "body.$[?(@.a == 1 || @.b =~ /x/)]", "body.$[?(@.a[?(@.b =~ /x/)])]",
			"body.$[?(@.a == 'y' && @.b =~ /(a+)+$/)]", "body.$[?(@.a == 'it\\'s' && @.b =~ /x/)]",
			"body.$[?(@.a == \"it's\" && @.b =~ /x/)]", "body.$[?(/x/ =~ @.a)]", "body.$[?(@.a == 'x =~ y')]",
			"body.$[?(@.a in ['=~'])]", "body.$['=~']" })
	void parseThrowsIllegalArgumentExceptionWhenThePathHasTheTextRegexMatch(String text) {
		assertThrows(IllegalArgumentException.class, () -> InvokerPath.parse(text));
	}

	/**
	 * The reader of Jayway JsonPath takes a last {@code [} for the end of the path and reads the steps before it, so
	 * the path would read as another text than it has.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "body.$.issues[", "body.$.a.b[", "header.$.a[", "body.$['a'][", "body.$[0][" })
	void parseThrowsIllegalArgumentExceptionWhenThePathEndsWithAnOpeningBracket(String text) {
		assertThrows(IllegalArgumentException.class, () -> InvokerPath.parse(text));
	}

	/**
	 * The reader of Jayway JsonPath names a part of the path in some messages, for example the text of a broken
	 * filter or the name of a function; a refusal of the dialect gives none of it, also not in a cause.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "body.$[?(@.%s ==)]", "body.$[?(@.%s == 'x)]", "body.$.%s(", "body.$[?(@.%s =~ /x/)]",
			"%s.$.a", "body.$.%s." })
	void parseThrowsAnExceptionWithoutThePathTextWhenThePathIsOutsideTheDialect(String form) {
		String marker = "ocMarker" + UUID.randomUUID().toString().replace("-", "");
		String text = form.formatted(marker);

		IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
				() -> InvokerPath.parse(text));

		for (Throwable cause = refusal; cause != null; cause = cause.getCause()) {
			assertFalse(String.valueOf(cause.getMessage()).contains(marker),
					"the message of " + cause.getClass().getName() + " holds the path text");
		}
	}

	/** The length counts the whole text, the prefix included. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsOf500Characters")
	void parseGivesTheSourceAndTheJsonPathWhenThePathHas500Characters(String form, String text) {
		assertEquals(MAX_LENGTH, text.length(), "the length of the path");

		InvokerPath path = InvokerPath.parse(text);

		assertAll(() -> assertEquals(PathSource.BODY, path.source()),
				() -> assertEquals(text.substring("body.".length()), path.jsonPath()));
	}

	static Stream<Arguments> pathsOf500Characters() {
		return Stream.of(arguments("a chain of 247 properties", chain(MAX_LENGTH)),
				arguments("1 quoted property", quoted(MAX_LENGTH)),
				arguments("240 nested parentheses",
						"body.$[?(" + "(".repeat(240) + "@.ab == 1" + ")".repeat(240) + ")]"),
				arguments("61 nested filters", "body.$.aaaaa" + "[?(@.a".repeat(61) + ")]".repeat(61)),
				arguments("a chain of 164 indexes", "body.$.a" + "[0]".repeat(164)));
	}

	/** A character outside the Basic Multilingual Plane is 1 character of the limit, although Java keeps it in 2. */
	@Test
	void parseGivesThePathWhenItHas500CharactersOutsideTheBasicMultilingualPlaneInAQuotedName() {
		String text = "body.$['" + "😀".repeat(MAX_LENGTH - "body.$['']".length()) + "']";
		assertEquals(MAX_LENGTH, text.codePointCount(0, text.length()), "the characters of the path");

		assertEquals(text.substring("body.".length()), InvokerPath.parse(text).jsonPath());
	}

	@Test
	void parseThrowsIllegalArgumentExceptionWhenThePathHas501CharactersOutsideTheBasicMultilingualPlane() {
		String text = "body.$['" + "😀".repeat(MAX_LENGTH + 1 - "body.$['']".length()) + "']";
		assertEquals(MAX_LENGTH + 1, text.codePointCount(0, text.length()), "the characters of the path");

		assertThrows(IllegalArgumentException.class, () -> InvokerPath.parse(text));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsOf501Characters")
	void parseThrowsIllegalArgumentExceptionWhenThePathHas501Characters(String form, String text) {
		assertEquals(MAX_LENGTH + 1, text.length(), "the length of the path");

		assertThrows(IllegalArgumentException.class, () -> InvokerPath.parse(text));
	}

	static Stream<Arguments> pathsOf501Characters() {
		return Stream.of(arguments("a chain of 247 properties, the last with 2 letters", chain(MAX_LENGTH + 1)),
				arguments("1 quoted property", quoted(MAX_LENGTH + 1)));
	}

	/** @return {@code body.$.a.a...}, with a last property {@code ab} when the length is odd */
	private static String chain(int length) {
		String path = "body.$" + ".a".repeat((length - "body.$".length()) / 2);
		return path.length() == length ? path : path + "b";
	}

	/** @return {@code body.$['aaa...']} */
	private static String quoted(int length) {
		return "body.$['" + "a".repeat(length - "body.$['']".length()) + "']";
	}

	/** @return {@code $['aaa...']} whose path with the prefix of the source has the number of characters */
	private static String quotedJsonPath(PathSource source, int length) {
		String prefix = source == PathSource.BODY ? "body." : "header.";
		return "$['" + "a".repeat(length - prefix.length() - "$['']".length()) + "']";
	}

	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("components")
	void constructorKeepsTheComponentsWhenThePathIsInTheDialect(PathSource source, String jsonPath) {
		InvokerPath path = new InvokerPath(source, jsonPath);

		assertAll(() -> assertEquals(source, path.source()), () -> assertEquals(jsonPath, path.jsonPath()));
	}

	/** The last 2 paths have 500 characters with the prefix of their source. */
	static Stream<Arguments> components() {
		return Stream.of(arguments(PathSource.HEADER, "$.cookies.SESSION"), arguments(PathSource.BODY, "$"),
				arguments(PathSource.BODY, quotedJsonPath(PathSource.BODY, MAX_LENGTH)),
				arguments(PathSource.HEADER, quotedJsonPath(PathSource.HEADER, MAX_LENGTH)));
	}

	/** The last 2 paths have 501 characters with the prefix of their source. */
	@ParameterizedTest(name = "{0} {1}")
	@MethodSource("refusedComponents")
	void constructorThrowsIllegalArgumentExceptionWhenThePathIsOutsideTheDialect(PathSource source,
			String jsonPath) {
		assertThrows(IllegalArgumentException.class, () -> new InvokerPath(source, jsonPath));
	}

	static Stream<Arguments> refusedComponents() {
		return Stream.of(arguments(PathSource.BODY, "$[?(@.a =~ /x/)]"), arguments(PathSource.HEADER, "$['=~']"),
				arguments(PathSource.BODY, "$..["), arguments(PathSource.BODY, ".a"),
				arguments(PathSource.BODY, "a"), arguments(PathSource.BODY, ""),
				arguments(PathSource.BODY, quotedJsonPath(PathSource.BODY, MAX_LENGTH + 1)),
				arguments(PathSource.HEADER, quotedJsonPath(PathSource.HEADER, MAX_LENGTH + 1)));
	}

	@Test
	void constructorThrowsNullPointerExceptionWhenTheSourceIsNull() {
		assertThrows(NullPointerException.class, () -> new InvokerPath(null, "$.a"));
	}

	@Test
	void constructorThrowsNullPointerExceptionWhenTheJsonPathIsNull() {
		assertThrows(NullPointerException.class, () -> new InvokerPath(PathSource.BODY, null));
	}

	@Test
	void constructorThrowsAnExceptionWithoutThePathTextWhenThePathIsOutsideTheDialect() {
		String marker = "ocMarker" + UUID.randomUUID().toString().replace("-", "");

		IllegalArgumentException refusal = assertThrows(IllegalArgumentException.class,
				() -> new InvokerPath(PathSource.BODY, "$[?(@." + marker + " ==)]"));

		for (Throwable cause = refusal; cause != null; cause = cause.getCause()) {
			assertFalse(String.valueOf(cause.getMessage()).contains(marker),
					"the message of " + cause.getClass().getName() + " holds the path text");
		}
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("pathsInTheirOrder")
	void compareToGivesTheOrderInBothDirectionsWhenThePathsAreDifferent(String difference, String first,
			String second) {
		InvokerPath before = InvokerPath.parse(first);
		InvokerPath after = InvokerPath.parse(second);

		assertAll(() -> assertTrue(before.compareTo(after) < 0, "the first path is before the second one"),
				() -> assertTrue(after.compareTo(before) > 0, "the second path is after the first one"));
	}

	/** The JSONPaths of the second row have 1 hash code. The source decides before the JSONPath, as the last row shows. */
	static Stream<Arguments> pathsInTheirOrder() {
		return Stream.of(arguments("the JSONPath", "body.$.max", "body.$.min"),
				arguments("the JSONPath with 1 hash code", "body.$.Aa", "body.$.BB"),
				arguments("a longer JSONPath", "header.$.max", "header.$.max.unit"),
				arguments("the source", "body.$.a", "header.$.a"),
				arguments("the source before the JSONPath", "body.$.b", "header.$.a"));
	}

	@Test
	void compareToGivesZeroWhenThePathsAreEqual() {
		assertEquals(0, InvokerPath.parse("body.$.a").compareTo(InvokerPath.parse("body.$.a")));
	}

	/**
	 * A definite path names 1 place. A quoted name names 1 place, also when it holds a character of a refused form,
	 * for example {@code :}, {@code ,}, {@code *}, {@code ..}, {@code ?} or parentheses. A negative index names 1
	 * place, and so does the path of the URL of 1 link in the {@code Link} headers.
	 */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "body.$", "header.$", "body.$.issues",
			"body.$.data.viewer.repositories.pageInfo.endCursor", "body.$['@odata.nextLink']",
			"header.$['Content-Type']", "body.$['a.b'].c", "body.$['p:receipt']['p:file']", "body.$['a,b']",
			"body.$['a*b']", "body.$['a..b']", "body.$['a?b']", "body.$['f(x)']", "body.$.issues[0]",
			"body.$.pages[-1].items", "body.$[0].a", "body.$.a[2][3]", "header.$.link.next",
			"header.$.x-ms-continuation", "header.$.total" })
	void isDefiniteGivesTrueWhenThePathNamesOnePlace(String text) {
		assertTrue(InvokerPath.parse(text).isDefinite());
	}

	/**
	 * A path with a wildcard, a deep scan, a filter, a slice, a list of names or indexes, or a function is not a
	 * definite path, also when Jayway JsonPath calls it definite, as for a function and a list of names at the end.
	 */
	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("indefinitePaths")
	void isDefiniteGivesFalseWhenThePathCanNameMoreThanOnePlaceOrHasAFunction(String form, String text) {
		assertFalse(InvokerPath.parse(text).isDefinite());
	}

	static Stream<Arguments> indefinitePaths() {
		return Stream.of(arguments("a wildcard index", "body.$.issues[*]"),
				arguments("a wildcard index in the middle", "body.$.issues[*].id"),
				arguments("a wildcard index at the root", "body.$[*]"),
				arguments("a wildcard name", "body.$.issues.*"), arguments("a wildcard name at the root", "body.$.*"),
				arguments("a wildcard in a header path", "header.$.link[*]"),
				arguments("a deep scan", "body.$..id"), arguments("a deep scan in the middle", "body.$.data..nodes"),
				arguments("a filter", "body.$.issues[?(@.a)]"),
				arguments("a filter with a comparison", "body.$.issues[?(@.a == 1)].id"),
				arguments("a slice", "body.$.issues[0:2]"), arguments("a slice without a start", "body.$.issues[:2]"),
				arguments("a slice of the last elements", "body.$.issues[-2:]"),
				arguments("a list of names at the end", "body.$.a['b','c']"),
				arguments("a list of names in the middle", "body.$['a','b'].c"),
				arguments("a list of indexes at the end", "body.$.a[0,1]"),
				arguments("a list of indexes in the middle", "body.$.a[0,1].b"),
				arguments("a function", "body.$.issues.length()"),
				arguments("a function in a header path", "header.$.total.length()"));
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(quoteCharacter = '"', value = { "body.$.count, count", "body.$['count'], count", "body.$[\"count\"], count",
			"body.$['ticket.id'], ticket.id", "body.$['a b'], a b", "body.$['it\\'s'], it's" })
	void onlyNameGivesTheNameWhenThePathIsOneName(String text, String name) {
		assertEquals(Optional.of(name), InvokerPath.parse(text).onlyName());
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "body.$", "body.$.ticket.id", "body.$.tag[0]", "body.$[0]", "body.$['a','b']", "body.$.*",
			"body.$..id", "body.$[?(@.a)]", "body.$.length()" })
	void onlyNameGivesNothingWhenThePathIsNotOneName(String text) {
		assertEquals(Optional.empty(), InvokerPath.parse(text).onlyName());
	}

	@ParameterizedTest(name = "{0} in {1}")
	@MethodSource("pathsWithAValue")
	void findsNothingInGivesFalseWhenTheDefinitePathFindsAValue(String text, Object json) {
		assertFalse(InvokerPath.parse(text).findsNothingIn(json));
	}

	static Stream<Arguments> pathsWithAValue() {
		return Stream.of(arguments("body.$", "text"), arguments("body.$", null), arguments("body.$", List.of()),
				arguments("body.$.a", Map.of("a", 5)), arguments("body.$.a", Collections.singletonMap("a", null)),
				arguments("body.$[0]", Collections.singletonList(null)), arguments("body.$['a.b']", Map.of("a.b", 1)),
				arguments("body.$.a[1].b", Map.of("a", List.of(1, Map.of("b", false)))),
				arguments("body.$.a[-1].b", Map.of("a", List.of(1, Map.of("b", "")))));
	}

	@ParameterizedTest(name = "{0} in {1}")
	@MethodSource("pathsWithoutAValue")
	void findsNothingInGivesTrueWhenTheJsonValueHasNoPlaceForTheDefinitePath(String text, Object json) {
		assertTrue(InvokerPath.parse(text).findsNothingIn(json));
	}

	static Stream<Arguments> pathsWithoutAValue() {
		return Stream.of(arguments("body.$.a", null), arguments("body.$.a", "a"), arguments("body.$.a", List.of("a")),
				arguments("body.$.a", Map.of("A", 5)), arguments("body.$.a.b", Map.of("a", 5)),
				arguments("body.$.a.b", Collections.singletonMap("a", null)), arguments("body.$[0]", null),
				arguments("body.$[0]", Map.of("0", 5)), arguments("body.$[0]", List.of()),
				arguments("body.$[-2]", List.of(1)), arguments("body.$.a.b", Map.of("a.b", 1)));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("indefinitePaths")
	void findsNothingInGivesFalseWhenThePathIsNotDefinite(String form, String text) {
		assertFalse(InvokerPath.parse(text).findsNothingIn(Map.of("other", 1)));
	}

	@Test
	void parseThrowsIllegalArgumentExceptionAndNoStackOverflowWhenAChainHasTenThousandIndexes() {
		String text = "body.$" + "[0]".repeat(DEPTH);

		assertThrows(IllegalArgumentException.class, () -> InvokerPath.parse(text));
	}

	@Test
	void parseThrowsIllegalArgumentExceptionAndNoStackOverflowWhenTenThousandFiltersAreNested() {
		String text = "body.$" + "[?(@".repeat(DEPTH) + ")]".repeat(DEPTH);

		assertThrows(IllegalArgumentException.class, () -> InvokerPath.parse(text));
	}

	@Test
	void parseThrowsIllegalArgumentExceptionAndNoStackOverflowWhenTenThousandParenthesesAreNested() {
		String text = "body.$[?(" + "(".repeat(DEPTH) + "@.a == 1" + ")".repeat(DEPTH) + ")]";

		assertThrows(IllegalArgumentException.class, () -> InvokerPath.parse(text));
	}

	@Test
	void parseThrowsIllegalArgumentExceptionAndNoStackOverflowWhenTenThousandSquareBracketsAreNested() {
		String text = "body.$" + "[".repeat(DEPTH) + "]".repeat(DEPTH);

		assertThrows(IllegalArgumentException.class, () -> InvokerPath.parse(text));
	}

	/** A record that holds the path, for example a step reference, shows the text of the path in its own text. */
	@Test
	void toStringShowsNoPartOfTheJsonPathWhenAFilterHasAValue() {
		String value = "Value-" + UUID.randomUUID();
		String text = "body.$.users[?(@.email == '" + value + "')].id";
		InvokerPath path = InvokerPath.parse(text);

		assertAll(() -> assertEquals("InvokerPath[source=BODY]", path.toString()),
				() -> assertFalse(new StepReference("login", path).toString().contains(value)),
				() -> assertEquals(text, path.text()));
	}

}
