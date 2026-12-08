package io.opencelium.common.invoker;

import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.invoker.PlaceholderText.Outcome;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The examination of a text against the items of a config gives its result without an exception and without a list:
 * an incorrect placeholder decides the result, also when it comes after a placeholder that names no item; else a
 * placeholder that names no item gives the unknown item, and else the text is correct. It reads the text by the same
 * rules as the constructor, so a text that the constructor refuses is exactly a text with an incorrect placeholder.
 */
class PlaceholderTextExamineTest {

	private static final Set<String> ITEMS = Set.of("url", "apiKey");

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", "https://desk.example.com", "{url}", "{url}/tickets/{apiKey}", "{url}{url}",
			"\\{token}", "\\\\{token}", "{url}/a\\:b", "a}b{url}", "DOMAIN\\desk {url}" })
	void examineIsCorrectWhenTheTextHasNoPlaceholderOrOnlyPlaceholdersThatNameAnItem(String text) {
		assertEquals(Outcome.CORRECT, PlaceholderText.examine(text, ITEMS));
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{token}", "{url}/{token}", "{token}{token}", "{token}{url}", "{1st}" })
	void examineIsUnknownItemWhenACorrectPlaceholderNamesNoItem(String text) {
		assertEquals(Outcome.UNKNOWN_ITEM, PlaceholderText.examine(text, ITEMS));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectPlaceholders")
	void examineIsIncorrectPlaceholderWhenAPlaceholderIsIncorrect(String form, String text) {
		assertEquals(Outcome.INCORRECT_PLACEHOLDER, PlaceholderText.examine(text, ITEMS));
	}

	static Stream<Arguments> incorrectPlaceholders() {
		return Stream.of(
				arguments("an empty item name", "{}"),
				arguments("a space in the item name", "{api key}"),
				arguments("an item name that starts with #", "{#token}"),
				arguments("an opening brace in the item name", "{api{key}"),
				arguments("an opening brace without a closing brace", "{url/tickets"),
				arguments("an opening brace at the end", "{url}{"),
				arguments("an incorrect placeholder after a placeholder that names no item", "{token}{api key}"),
				arguments("an incorrect placeholder after a correct one", "{url}{#token}"));
	}

	/** The same texts: the constructor refuses exactly the texts that the examination calls incorrect. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", "{url}", "{token}", "{}", "{api key}", "{#token}", "{api{key}", "{url/tickets",
			"{url}{", "{token}{api key}", "\\{url}", "\\\\{url}", "a}b{url}", "{url}}" })
	void constructorRefusesTheTextExactlyWhenTheExaminationIsIncorrectPlaceholder(String text) {
		boolean incorrect = PlaceholderText.examine(text, ITEMS) == Outcome.INCORRECT_PLACEHOLDER;
		boolean refused = false;
		try {
			new PlaceholderText(text);
		}
		catch (IllegalArgumentException ex) {
			refused = true;
		}

		assertEquals(incorrect, refused);
	}

	@Test
	void examineIsCorrectWhenTheTextIsLongAndEachPlaceholderNamesAnItem() {
		String text = "{url}".repeat(200_000);

		assertEquals(Outcome.CORRECT, PlaceholderText.examine(text, ITEMS));
	}

	@Test
	void examineIsIncorrectPlaceholderWhenTheTextIsLongAndItsLastPlaceholderIsIncorrect() {
		String text = "{token}".repeat(200_000) + "{a b}";

		assertEquals(Outcome.INCORRECT_PLACEHOLDER, PlaceholderText.examine(text, ITEMS));
	}

}
