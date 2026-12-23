package io.opencelium.common.invoker;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The end of the placeholder that starts at an index of a text is the index after its closing brace. The placeholder
 * ends at the next closing brace, also when the characters between the braces are no item name. A text without a
 * closing brace after the start gives -1.
 */
class PlaceholderTextEndTest {

	@ParameterizedTest(name = "{0} from {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{url}                | 0 | 5
			{url} == {token}     | 0 | 5
			{url} == {token}     | 9 | 16
			1 == {url}/a}        | 5 | 10
			{it's} == 'a'        | 0 | 6
			""")
	void endOfGivesTheIndexAfterTheClosingBraceWhenAPlaceholderStartsAtTheIndex(String text, int start, int end) {
		assertEquals(end, PlaceholderText.endOf(text, start));
	}

	/** The reader of the text can then examine the characters between the braces. */
	@ParameterizedTest(name = "{0} from {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{} == 5              | 0 | 2
			{my token} == 5      | 0 | 10
			5 == {a{b} == {c}    | 5 | 10
			""")
	void endOfGivesTheIndexAfterTheNextClosingBraceWhenTheItemNameIsEmptyOrIncorrect(String text, int start, int end) {
		assertEquals(end, PlaceholderText.endOf(text, start));
	}

	@ParameterizedTest(name = "{0} from {1}")
	@CsvSource(delimiter = '|', quoteCharacter = '`', textBlock = """
			{                    | 0
			{url == 5            | 0
			{url} == {token      | 9
			""")
	void endOfGivesMinus1WhenTheTextHasNoClosingBraceAfterTheStart(String text, int start) {
		assertEquals(-1, PlaceholderText.endOf(text, start));
	}

}
