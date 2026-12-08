package io.opencelium.common.invoker;

import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A placeholder {@code {name}} in a URL, a header value or a default value names an item of the config. An item name is
 * not empty, has no brace and no white space character, and does not start with {@code #}; each other character is
 * permitted, also a digit at the start and a letter outside ASCII. <code>\{</code> and {@code \:} give the characters
 * of the brace and the colon, so <code>\{</code> starts no placeholder. The reader goes from left to right: in
 * {@code \\{url}} the first backslash is plain text and the second one escapes the brace. A backslash before another
 * character and a closing brace without an opening brace are plain text. The constructor refuses a text with an
 * incorrect placeholder with an {@link IllegalArgumentException} whose message holds no part of the text.
 */
class PlaceholderTextTest {

	@Test
	void namesGivesTheItemNameOfEachPlaceholderInTheOrderOfTheTextWhenTheTextHasTwo() {
		assertEquals(List.of("url", "tenant"), new PlaceholderText("{url}/tickets/{tenant}").names());
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "https://desk.example.com/tickets", "Example Desk", "3" })
	void namesIsEmptyWhenTheTextHasNoPlaceholder(String text) {
		assertEquals(List.of(), new PlaceholderText(text).names());
	}

	@Test
	void namesGivesOnlyTheUnescapedPlaceholderWhenABackslashStandsBeforeAnOpeningBrace() {
		assertEquals(List.of("tenant"), new PlaceholderText("\\{url}/{tenant}").names());
	}

	@Test
	void namesIsEmptyWhenTwoBackslashesStandBeforeAnOpeningBrace() {
		assertEquals(List.of(), new PlaceholderText("\\\\{url}").names());
	}

	@Test
	void namesGivesThePlaceholderWhenABackslashStandsBeforeAColon() {
		assertEquals(List.of("url"), new PlaceholderText("{url}/tickets\\:search").names());
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "a}b{url}", "{url}}", "}{url}" })
	void namesGivesThePlaceholderWhenAClosingBraceHasNoOpeningBrace(String text) {
		assertEquals(List.of("url"), new PlaceholderText(text).names());
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "DOMAIN\\desk {url}", "\\d+{url}", "{url}\\}", "{url}C:\\temp\\" })
	void namesGivesThePlaceholderWhenABackslashStandsBeforeAnotherCharacter(String text) {
		assertEquals(List.of("url"), new PlaceholderText(text).names());
	}

	/** The item name rule excludes only the braces, the white space and a {@code #} at the start. */
	@Test
	void namesGivesEachItemNameWhenTheNamesHaveDigitsDotsColonsHashesAndLettersOutsideAscii() {
		assertEquals(List.of("1st", "api.key", "ключ", "x:y", "a#b", "api_key-2"),
				new PlaceholderText("{1st}/{api.key}/{ключ}/{x:y}/{a#b}/{api_key-2}").names());
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectPlaceholders")
	void constructorRefusesTheTextWhenAPlaceholderIsIncorrect(String form, String text) {
		assertThrows(IllegalArgumentException.class, () -> new PlaceholderText(text));
	}

	/** The no-break space is a white space character too. */
	static Stream<Arguments> incorrectPlaceholders() {
		return Stream.of(
				arguments("an empty item name", "{url}/{}"),
				arguments("a space in the item name", "{api key}"),
				arguments("a tab in the item name", "{api\tkey}"),
				arguments("a line break in the item name", "{api\nkey}"),
				arguments("a no-break space in the item name", "{api\u00A0key}"),
				arguments("an item name that starts with #", "{#token}"),
				arguments("an opening brace in the item name", "{api{key}"),
				arguments("an opening brace without a closing brace", "{url/tickets"),
				arguments("an opening brace at the end", "{url}/tickets{"),
				arguments("an incorrect placeholder before a correct one", "{api key}{url}"));
	}

	/** {@code %s} is the place of the marker in the text. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectPlaceholdersWithAMarker")
	void constructorRefusesTheTextWithoutAPartOfItInTheMessageWhenAPlaceholderIsIncorrect(String form, String text) {
		String marker = marker();

		String message = assertThrows(IllegalArgumentException.class,
				() -> new PlaceholderText(text.formatted(marker)))
			.getMessage();

		assertFalse(message != null && message.contains(marker), "The message of the refusal holds the text.");
	}

	static Stream<Arguments> incorrectPlaceholdersWithAMarker() {
		return Stream.of(
				arguments("an opening brace without a closing brace", "{%s"),
				arguments("a space in the item name", "{%s key}"),
				arguments("an item name that starts with #", "{#%s}"),
				arguments("an opening brace in the item name", "{%s{x}"));
	}

	/** A header value can hold a credential, and a log line can show the text of a record. */
	@Test
	void toStringShowsNoPartOfTheTextWhenTheTextHasAValue() {
		String marker = marker();

		String text = new PlaceholderText("Bearer " + marker + " {url}").toString();

		assertFalse(text.contains(marker), "The text of the record shows the value: " + text);
	}

	/** A text that occurs in no other place; letters and digits only. */
	private static String marker() {
		return "ocMarker" + UUID.randomUUID().toString().replace("-", "");
	}

}
