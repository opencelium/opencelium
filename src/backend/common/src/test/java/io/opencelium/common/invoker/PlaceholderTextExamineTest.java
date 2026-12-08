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
 * placeholder that names no item gives the unknown item, and else the text is correct. An opening brace that no
 * backslash escapes, followed by {@code #}, is a step reference {@code {#stepId.path}} and never a placeholder, because
 * an item name does not start with {@code #}: the text has a step reference, also when the reference is incomplete or
 * a placeholder before it names no item. A brace in the path of a step reference does not change the result. It reads
 * the text by the same rules as the constructor, so a text that the constructor refuses is exactly a text with an
 * incorrect placeholder or a step reference: a step reference is permitted only in the text of an item.
 */
class PlaceholderTextExamineTest {

	private static final Set<String> ITEMS = Set.of("url", "apiKey");

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", "https://desk.example.com", "{url}", "{url}/tickets/{apiKey}", "{url}{url}",
			"\\{token}", "\\\\{token}", "{url}/a\\:b", "a}b{url}", "DOMAIN\\desk {url}", "\\{#login.body.$.x}",
			"\\\\{#login.body.$.x}", "{url}/\\{#token}" })
	void examineIsCorrectWhenTheTextHasNoPlaceholderOrOnlyPlaceholdersThatNameAnItem(String text) {
		assertEquals(Outcome.CORRECT, PlaceholderText.examine(text, ITEMS));
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{token}", "{url}/{token}", "{token}{token}", "{token}{url}", "{1st}",
			"\\{#login.body.$.x}{token}" })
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
				arguments("an opening brace in the item name", "{api{key}"),
				arguments("an opening brace without a closing brace", "{url/tickets"),
				arguments("an opening brace at the end", "{url}{"),
				arguments("an incorrect placeholder after a placeholder that names no item", "{token}{api key}"),
				arguments("an incorrect placeholder after a correct one", "{url}{api key}"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("stepReferences")
	void examineIsStepReferenceWhenTheTextHasAnUnescapedStepReference(String form, String text) {
		assertEquals(Outcome.STEP_REFERENCE, PlaceholderText.examine(text, ITEMS));
	}

	static Stream<Arguments> stepReferences() {
		return Stream.of(
				arguments("a step reference", "{#login.body.$.access_token}"),
				arguments("a step reference after a text", "Bearer {#login.header.$.Authorization}"),
				arguments("a step reference after a placeholder", "{url}/{#login.body.$.tenant}"),
				arguments("a step reference after a placeholder that names no item", "{token}{#login.body.$.x}"),
				arguments("a step reference after an escaped brace", "\\{url}{#login.body.$.x}"),
				arguments("an item name that starts with #", "{#token}"),
				arguments("only the start of a step reference", "{#"),
				arguments("a step reference without a closing brace", "{#login.body.$.x"),
				arguments("a closing brace in a quoted name of the path", "{#login.body.$['a}b']}"),
				arguments("an opening brace in a filter of the path", "{#login.body.$[?(@.a == '{')]}"),
				arguments("2 step references", "{#login.body.$.a}{#login.body.$.b}"));
	}

	/** The reader goes through 1 MB of correct placeholders and finds the step reference at the end. */
	@Test
	void examineIsStepReferenceWhenTheTextIsLongAndEndsWithAStepReference() {
		String text = "{url}".repeat(200_000) + "{#login.body.$.x}";

		assertEquals(Outcome.STEP_REFERENCE, PlaceholderText.examine(text, ITEMS));
	}

	@Test
	void examineIsStepReferenceWhenTheTextIsAStepReferenceWithAMillionQuotedBraces() {
		String text = "{#login.body.$['" + "}{".repeat(500_000) + "']}";

		assertEquals(Outcome.STEP_REFERENCE, PlaceholderText.examine(text, ITEMS));
	}

	/**
	 * The same texts: the constructor refuses exactly the texts that the examination calls incorrect or a text with a
	 * step reference, because the record holds a text outside an item.
	 */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", "{url}", "{token}", "{}", "{api key}", "{#token}", "{api{key}", "{url/tickets",
			"{url}{", "{token}{api key}", "\\{url}", "\\\\{url}", "a}b{url}", "{url}}", "{#login.body.$.x}",
			"Bearer {#login.header.$.Authorization}", "\\{#login.body.$.x}" })
	void constructorRefusesTheTextExactlyWhenTheExaminationIsIncorrectPlaceholderOrStepReference(String text) {
		Outcome outcome = PlaceholderText.examine(text, ITEMS);
		boolean incorrect = outcome == Outcome.INCORRECT_PLACEHOLDER || outcome == Outcome.STEP_REFERENCE;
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
