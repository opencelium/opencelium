package io.opencelium.common.invoker;

import java.util.BitSet;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The places of the placeholders in a text in which each other brace is plain text: an opening brace that starts no
 * correct placeholder changes nothing for the placeholders after it. A backslash before an opening brace makes it plain
 * text, and the start of a reference is no placeholder.
 */
class PlaceholderTextPositionsTest {

	/** The second column has a star in place of each character of a placeholder. */
	@ParameterizedTest(name = "{0}")
	@CsvSource(delimiter = '|', textBlock = """
			{token}                | *******
			Basic {token}          | Basic *******
			{url}/{tenant:id}/a    | *****/***********/a
			{my token} {token}     | {my token} *******
			{} {token}             | {} *******
			{{token}               | {*******
			{token}}               | *******}
			{"a": {b}}             | {"a": ***}
			{##global.id} {token}  | {##global.id} *******
			{#global.id}           | {#global.id}
			\\{token} {a}          | \\{token} ***
			{token                 | {token
			Bearer abc             | Bearer abc
			""")
	void positionsInGivesEachCharacterOfThePlaceholdersWhenATextAlsoHasOtherBraces(String text, String marked) {
		BitSet positions = PlaceholderText.positionsIn(text);

		StringBuilder found = new StringBuilder(text);
		positions.stream().forEach(i -> found.setCharAt(i, '*'));
		assertEquals(marked, found.toString());
	}

	/** A reader that looks for the end of the text again at each opening brace needs many minutes. */
	@Test
	@Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
	void positionsInGivesThePlaceholderInAShortTimeWhenTheTextHas1000000OpeningBraces() {
		assertEquals("{a}".length(), PlaceholderText.positionsIn("{".repeat(1_000_000) + "{a}").cardinality());
	}

}
