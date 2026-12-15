package io.opencelium.common.invoker;

import java.util.ArrayList;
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
 * <p>
 * {@link PlaceholderText#forEachName} gives the item names of a text 1 at a time, by the same rules: in the order of
 * the text, 1 time for each placeholder. It refuses a text with an incorrect placeholder or a step reference with an
 * {@link IllegalArgumentException} whose message holds no part of the text, after it has given the names before the
 * refused part.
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

	/** A name that occurs 2 times is given 2 times, so that each placeholder is 1 call. */
	@Test
	void forEachNameGivesEachItemNameInTheOrderOfTheTextWhenANameOccursTwice() {
		assertEquals(List.of("url", "tenant", "url"), namesOf("{url}/{tenant}/{url}"));
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "https://desk.example.com/tickets", "Example Desk", "3", "", "a}b" })
	void forEachNameGivesNoNameWhenTheTextHasNoPlaceholder(String text) {
		assertEquals(List.of(), namesOf(text));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("textsWithEscapes")
	void forEachNameGivesNoNameForAnEscapedBraceWhenABackslashStandsBeforeABraceOrAColon(String form, String text,
			List<String> names) {
		assertEquals(names, namesOf(text));
	}

	static Stream<Arguments> textsWithEscapes() {
		return Stream.of(
				arguments("an escaped opening brace", "\\{url}/{tenant}", List.of("tenant")),
				arguments("an escaped colon", "{url}/tickets\\:search", List.of("url")),
				arguments("only escaped braces", "\\{url}\\{tenant}", List.of()));
	}

	/** {@code %s} is the place of the marker in the text. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("refusedTextsWithAMarker")
	void forEachNameThrowsWithoutAPartOfTheTextInTheMessageWhenTheTextHasAnIncorrectPlaceholderOrAStepReference(
			String form, String text) {
		String marker = marker();

		String message = assertThrows(IllegalArgumentException.class,
				() -> PlaceholderText.forEachName(text.formatted(marker), name -> {
				}))
			.getMessage();

		assertFalse(message != null && message.contains(marker), "The message of the refusal holds the text.");
	}

	static Stream<Arguments> refusedTextsWithAMarker() {
		return Stream.of(
				arguments("an opening brace without a closing brace", "{%s"),
				arguments("a space in the item name", "{%s key}"),
				arguments("an opening brace in the item name", "{%s{x}"),
				arguments("a step reference", "{#%s.body.$.token}"),
				arguments("a step reference after a placeholder", "{url}/{#login.body.$.%s}"));
	}

	@ParameterizedTest(name = "\"{0}\"")
	@MethodSource("textsWithALaterRefusedPart")
	void forEachNameGivesTheNamesBeforeTheRefusedPartAndThenThrowsWhenTheTextHasALaterIncorrectPart(String text,
			List<String> names) {
		List<String> given = new ArrayList<>();

		assertThrows(IllegalArgumentException.class, () -> PlaceholderText.forEachName(text, given::add));

		assertEquals(names, given);
	}

	static Stream<Arguments> textsWithALaterRefusedPart() {
		return Stream.of(
				arguments("{a}{b}{c d}{e}", List.of("a", "b")),
				arguments("{a}{#login.body.$.token}{b}", List.of("a")));
	}

	@Test
	void forEachNameThrowsNullPointerExceptionWhenTheTextIsNull() {
		assertThrows(NullPointerException.class, () -> PlaceholderText.forEachName(null, name -> {
		}));
	}

	@Test
	void forEachNameThrowsNullPointerExceptionWhenTheActionIsNull() {
		assertThrows(NullPointerException.class, () -> PlaceholderText.forEachName("{url}", null));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("escapedTexts")
	void withoutEscapesGivesTheEscapedCharacterWhenABackslashStandsBeforeABraceOrAColon(String form, String text,
			String expected) {
		assertEquals(expected, PlaceholderText.withoutEscapes(text));
	}

	static Stream<Arguments> escapedTexts() {
		return Stream.of(
				arguments("an escaped opening brace", "\\{tenant}", "{tenant}"),
				arguments("an escaped colon", "eu\\:west", "eu:west"),
				arguments("an escaped brace and an escaped colon", "Desk \\{eu\\:1}", "Desk {eu:1}"),
				arguments("only escapes", "\\{\\{\\:", "{{:"),
				arguments("2 backslashes before an opening brace", "\\\\{tenant}", "\\{tenant}"),
				arguments("2 backslashes before a colon", "10\\\\:30", "10\\:30"));
	}

	/** Only an opening brace and a colon have an escape, so each other backslash is a character of the text. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "https://desk.example.com", "", "C:\\temp\\", "\\d+", "a\\}b", "DOMAIN\\desk", "end\\" })
	void withoutEscapesGivesTheSameTextWhenTheTextHasNoEscape(String text) {
		assertEquals(text, PlaceholderText.withoutEscapes(text));
	}

	/** A header value can hold a credential, and a log line can show the text of a record. */
	@Test
	void toStringShowsNoPartOfTheTextWhenTheTextHasAValue() {
		String marker = marker();

		String text = new PlaceholderText("Bearer " + marker + " {url}").toString();

		assertFalse(text.contains(marker), "The text of the record shows the value: " + text);
	}

	/** @return the item names that {@link PlaceholderText#forEachName} gives for the text, in the order of the calls */
	private static List<String> namesOf(String text) {
		List<String> names = new ArrayList<>();
		PlaceholderText.forEachName(text, names::add);
		return names;
	}

	/** A text that occurs in no other place; letters and digits only. */
	private static String marker() {
		return "ocMarker" + UUID.randomUUID().toString().replace("-", "");
	}

}
