package io.opencelium.core.invoker.names;

import java.util.List;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.invoker.names.OldQuery.Pair;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class OldQueryTest {

	@ParameterizedTest(name = "{0}")
	@MethodSource("queries")
	void streamOfGivesTheDecodedNamesAndValuesInTheirOrderWhenTheQueryHasPairs(String rule, String query,
			List<Tuple> pairs) {
		assertThat(OldQuery.streamOf(query)).extracting(Pair::name, OldQueryTest::decodedValueOf).isEqualTo(pairs);
	}

	static Stream<Arguments> queries() {
		return Stream.of(arguments("2 pairs", "state=open&limit=50", List.of(pair("state", "open"), pair("limit", "50"))),
				arguments("an encoded name and an encoded value", "filter%2Ename=web%20server",
						List.of(pair("filter.name", "web server"))),
				arguments("a character of 2 bytes", "city=Z%C3%BCrich", List.of(pair("city", "Zürich"))),
				arguments("an encoded separator of a pair", "q=a%26b%3Dc", List.of(pair("q", "a&b=c"))),
				arguments("a second equals sign", "q=a=b", List.of(pair("q", "a=b"))),
				arguments("a plus sign", "a+b=c+d%20e", List.of(pair("a+b", "c+d e"))),
				arguments("a pair without an equals sign", "verbose&limit=50",
						List.of(pair("verbose", ""), pair("limit", "50"))),
				arguments("nothing between 2 separators and at the end", "a=1&&b=2&",
						List.of(pair("a", "1"), pair("b", "2"))),
				arguments("a pair with an empty name", "=5&a=1", List.of(pair("a", "1"))),
				arguments("a name that occurs 2 times", "tag=a&state=open&tag=b",
						List.of(pair("tag", "a"), pair("state", "open"), pair("tag", "b"))),
				arguments("an encoded brace", "a%7Bb=%7B%23c%7D", List.of(pair("a{b", "{#c}"))));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsThatStayEncoded")
	void streamOfKeepsTheFullTextEncodedWhenAPartOfItHasNoCorrectDecoding(String rule, String encoded) {
		assertThat(OldQuery.streamOf("q=" + encoded)).as("the value")
			.extracting(Pair::name, OldQueryTest::decodedValueOf)
			.containsExactly(pair("q", encoded));
		assertThat(OldQuery.streamOf(encoded + "=5")).as("the name")
			.extracting(Pair::name, OldQueryTest::decodedValueOf)
			.containsExactly(pair(encoded, "5"));
	}

	/// Each text also has a correct sequence, which must stay encoded too.
	static Stream<Arguments> textsThatStayEncoded() {
		return Stream.of(arguments("no hexadecimal digits", "a%20b%ZZ"), arguments("1 digit at the end", "a%20b%2"),
				arguments("a percent sign at the end", "a%20b%"), arguments("bytes that are not UTF-8", "a%20b%FF"),
				arguments("the character U+FFFD", "a%20b%EF%BF%BD"),
				arguments("a character that XML 1.0 cannot hold", "a%20b%00"));
	}

	@Test
	void streamOfGivesNoPairWhenTheQueryIsEmpty() {
		assertThat(OldQuery.streamOf("")).isEmpty();
	}

	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			note=%7Btoken%7D | %7Btoken%7D
			note={token}     | {token}
			note=a%20b%ZZ    | a%20b%ZZ
			note=a=b%3D      | a=b%3D
			note             | ``
			""")
	void streamOfGivesTheOldValueAsTheUrlHasItWhenThePairHasAnEncodedValueOrNone(String query, String oldValue) {
		assertThat(OldQuery.streamOf(query)).extracting(Pair::oldValue).containsExactly(oldValue);
	}

	/// A query can have a credential, and a log line can show the text of a record.
	@Test
	void streamOfGivesPairsWithoutTheirTextsInTheirTextFormWhenTheQueryHasValues() {
		assertThat(OldQuery.streamOf("name4711=value%204711").toList().toString()).doesNotContain("name4711", "value 4711",
				"value%204711");
	}

	private static String decodedValueOf(Pair pair) {
		return OldQuery.decodedOrOld(pair.oldValue());
	}

	private static Tuple pair(String name, String value) {
		return tuple(name, value);
	}

}
