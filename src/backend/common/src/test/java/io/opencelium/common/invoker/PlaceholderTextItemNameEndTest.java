package io.opencelium.common.invoker;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The end of the item name that starts at an index of a text is the index of the first character that an item name
 * cannot have there: a brace, a white space character, or {@code #} at the start. It is the length of the text when no
 * such character follows. A reader of a longer text thus finds the closing brace of a placeholder, or the character that
 * is at its place.
 */
class PlaceholderTextItemNameEndTest {

	@ParameterizedTest(name = "{0} from {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{url}                | 1 | 4
			{url} == {token}     | 1 | 4
			{url} == {token}     | 10 | 15
			{it's} == 'a'        | 1 | 5
			{a#b}                | 1 | 4
			""")
	void endOfItemNameGivesTheIndexOfTheClosingBraceWhenAPlaceholderIsCorrect(String text, int start, int end) {
		assertEquals(end, PlaceholderText.endOfItemName(text, start));
	}

	/** The last text has a no-break space. */
	@ParameterizedTest(name = "{0} from {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{my token} == 5      | 1 | 3
			{a{b} == {c}         | 1 | 2
			{url == 5 && {token} | 1 | 4
			{my\u00A0token}      | 1 | 3
			""")
	void endOfItemNameGivesTheFirstIncorrectCharacterWhenTheItemNameIsIncorrect(String text, int start, int end) {
		assertEquals(end, PlaceholderText.endOfItemName(text, start));
	}

	@ParameterizedTest(name = "{0} from {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{} == 5              | 1
			{ url}               | 1
			{#global.id}         | 1
			{                    | 1
			""")
	void endOfItemNameGivesTheStartWhenNoItemNameStartsThere(String text, int start) {
		assertEquals(start, PlaceholderText.endOfItemName(text, start));
	}

	/** The last text ends with a character of 2 UTF-16 units. */
	@ParameterizedTest(name = "{0} from {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{url                 | 1 | 4
			{url} == {token      | 10 | 15
			{\uD83D\uDE00        | 1 | 3
			""")
	void endOfItemNameGivesTheLengthOfTheTextWhenTheTextEndsWithTheItemName(String text, int start, int end) {
		assertEquals(end, PlaceholderText.endOfItemName(text, start));
	}

}
