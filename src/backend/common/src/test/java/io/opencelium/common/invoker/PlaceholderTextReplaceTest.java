package io.opencelium.common.invoker;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@link PlaceholderText#replacePlaceholders} builds a text with the value of each placeholder, by the rules of the
 * reader of the other operations: from left to right, once. {@code \{} and {@code \:} give their characters, a
 * backslash before another character stays, and a value is not read again, so a brace in a value is plain text. The
 * method refuses a text with an incorrect placeholder or a step reference with an {@link IllegalArgumentException}
 * whose message holds no part of the text, and a value that is {@code null} with a {@link NullPointerException}.
 */
class PlaceholderTextReplaceTest {

	private static final Map<String, String> VALUES = Map.of("host", "api.example.com", "team", "blue", "empty", "");

	@Test
	void replacePlaceholdersGivesTheValueOfEachPlaceholderInTheOrderOfTheTextWhenTheTextHasSeveral() {
		List<String> asked = new ArrayList<>();

		String replaced = PlaceholderText.replacePlaceholders("https://{host}/{team}/{host}", name -> {
			asked.add(name);
			return VALUES.get(name);
		});

		assertEquals("https://api.example.com/blue/api.example.com", replaced);
		assertEquals(List.of("host", "team", "host"), asked);
	}

	@Test
	void replacePlaceholdersGivesTheSameTextWhenTheTextHasNoPlaceholder() {
		assertEquals("https://desk.example.com/tickets",
				PlaceholderText.replacePlaceholders("https://desk.example.com/tickets", name -> "unused"));
	}

	@Test
	void replacePlaceholdersGivesNoCharacterForAPlaceholderWhenItsValueIsEmpty() {
		assertEquals("https:///status", PlaceholderText.replacePlaceholders("https://{empty}/status", VALUES::get));
	}

	@Test
	void replacePlaceholdersGivesTheCharacterOfTheEscapeWhenABackslashStandsBeforeAnOpeningBraceOrAColon() {
		assertEquals("{host}/tickets:close/api.example.com",
				PlaceholderText.replacePlaceholders("\\{host}/tickets\\:close/{host}", VALUES::get));
	}

	@Test
	void replacePlaceholdersKeepsTheBackslashWhenABackslashStandsBeforeAnotherCharacter() {
		assertEquals("DOMAIN\\desk blue\\", PlaceholderText.replacePlaceholders("DOMAIN\\desk {team}\\", VALUES::get));
	}

	/** The first backslash is plain text, and the second one escapes the brace. */
	@Test
	void replacePlaceholdersGivesABackslashAndABraceWhenTwoBackslashesStandBeforeAnOpeningBrace() {
		assertEquals("\\{host}", PlaceholderText.replacePlaceholders("\\\\{host}", VALUES::get));
	}

	@Test
	void replacePlaceholdersDoesNotReadTheValueAgainWhenTheValueHasBracesAndBackslashes() {
		assertEquals("a{team}\\{host}b", PlaceholderText.replacePlaceholders("a{x}b", name -> "{team}\\{host}"));
	}

	@Test
	void replacePlaceholdersKeepsAClosingBraceWhenTheClosingBraceHasNoOpeningBrace() {
		assertEquals("a}b api.example.com}", PlaceholderText.replacePlaceholders("a}b {host}}", VALUES::get));
	}

	/** The refusals are those of the constructor, and no refusal shows a part of the text. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{host", "{host/status", "{}", "{ho st}", "{ho{st}", "{#login.body.$.token}",
			"{host}/{#id}", "{host}/{" })
	void replacePlaceholdersThrowsWithoutAPartOfTheTextWhenThePlaceholderIsIncorrectOrAStepReference(String text) {
		assertThrows(IllegalArgumentException.class, () -> new PlaceholderText(text));

		IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
				() -> PlaceholderText.replacePlaceholders(text, name -> "value"));

		assertFalse(refused.getMessage().contains("host"), "the message of the refusal holds a part of the text");
		assertFalse(refused.getMessage().contains("login"), "the message of the refusal holds a part of the text");
	}

	@Test
	void replacePlaceholdersThrowsWithoutTheValueWhenAValueIsNull() {
		String secret = "Key-" + UUID.randomUUID();

		NullPointerException refused = assertThrows(NullPointerException.class,
				() -> PlaceholderText.replacePlaceholders(secret + "{host}", name -> null));

		assertFalse(String.valueOf(refused.getMessage()).contains(secret), "the message holds a part of the text");
	}

}
