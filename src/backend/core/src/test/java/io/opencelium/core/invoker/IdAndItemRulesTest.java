package io.opencelium.core.invoker;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.InvokerCheckRun.Found;

import static io.opencelium.core.invoker.InvokerCheckRun.errorsOf;
import static io.opencelium.core.invoker.InvokerCheckRun.example;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each incorrect ID of an operation and each incorrect item of the config with its line number, its
 * element path and its error code:
 * <ul>
 * <li>An ID has 1 to 100 characters. It starts with a letter and has only letters, digits, {@code _} and {@code -}; a
 * letter of an ID is an ASCII letter, because an ID also names a path parameter in a URL.</li>
 * <li>An item name is not empty, has no brace and no white space character, and does not start with {@code #}. Each
 * other character is permitted, also a digit at the start and a letter outside ASCII.</li>
 * <li>Only a public item has a default value, the text of the element; a text of only spaces and line breaks is no
 * text.</li>
 * <li>A private item has no required flag, also not {@code required="false"}.</li>
 * </ul>
 * Each test changes 1 part of the example file, so that the file has exactly the errors of that part. The element path
 * and the line follow the rules of the structure check: an error in an attribute has the path of the attribute, and an
 * error in the text of an element has the path of the element. The errors are in the order of the file.
 */
class IdAndItemRulesTest {

	private static final String OPERATION_2 = "/invoker/operations/operation[2]";

	private static final String OPERATION_2_TAG = "    <operation id=\"createTicket\" name=\"Create a ticket\">";

	private static final String ITEM_2 = "    <item name=\"apiKey\" access=\"protected\" required=\"true\"/>";

	private static final String END_OF_OPERATIONS = "  </operations>";

	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectIds")
	void checkGivesInvalidIdAtTheIdWhenTheIdOfAnOperationBreaksTheIdRule(String form, String id) {
		String file = example(OPERATION_2_TAG, "    <operation id=\"" + id + "\" name=\"Create a ticket\">");

		assertThat(errorsOf(file)).containsExactly(new Found(28, OPERATION_2 + "/@id", "invalid-id"));
	}

	static Stream<Arguments> incorrectIds() {
		return Stream.of(
				arguments("an empty ID", ""),
				arguments("101 characters", "a".repeat(101)),
				arguments("a digit at the start", "2createTicket"),
				arguments("an underscore at the start", "_createTicket"),
				arguments("a hyphen at the start", "-createTicket"),
				arguments("a space", "create Ticket"),
				arguments("a dot", "create.ticket"),
				arguments("a letter outside ASCII", "créerTicket"));
	}

	/** A third operation with an incorrect ID shows that the check examines each ID and names only the incorrect one. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("correctIds")
	void checkGivesInvalidIdOnlyAtTheIncorrectIdWhenTheOtherIdHasOneTo100LettersDigitsUnderscoresAndHyphens(
			String form, String id) {
		String file = withOperation("1other",
				example(OPERATION_2_TAG, "    <operation id=\"" + id + "\" name=\"Create a ticket\">"));

		assertThat(errorsOf(file))
			.containsExactly(new Found(39, "/invoker/operations/operation[3]/@id", "invalid-id"));
	}

	static Stream<Arguments> correctIds() {
		return Stream.of(
				arguments("1 letter", "x"),
				arguments("100 characters", "a".repeat(100)),
				arguments("an underscore and a hyphen", "Create_Ticket-2"),
				arguments("a digit at the end", "createTicket2"));
	}

	/** The new item is the third item, on the line of the second. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("incorrectItemNames")
	void checkGivesInvalidItemNameAtTheNameWhenTheNameOfAnItemBreaksTheItemNameRule(String form, String name) {
		String file = example(ITEM_2, ITEM_2 + "<item name=\"" + name + "\" access=\"public\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(5, "/invoker/config/item[3]/@name", "invalid-item-name"));
	}

	/** A character reference keeps a tab and a no-break space in an attribute. */
	static Stream<Arguments> incorrectItemNames() {
		return Stream.of(
				arguments("an empty name", ""),
				arguments("an opening brace", "api{Key"),
				arguments("a closing brace", "api}Key"),
				arguments("a space", "api Key"),
				arguments("a tab", "api&#9;Key"),
				arguments("a no-break space", "api&#160;Key"),
				arguments("a # at the start", "#apiKey"));
	}

	/** A fourth item with an incorrect name shows that the check examines each name and names only the incorrect one. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "1st", "api.key", "ключ", "x:y", "a#b", "api_key-2" })
	void checkGivesInvalidItemNameOnlyAtTheIncorrectNameWhenTheOtherNameHasNoBraceNoSpaceAndNoHashAtTheStart(
			String name) {
		String file = example(ITEM_2,
				ITEM_2 + "<item name=\"" + name + "\" access=\"public\"/><item name=\"#bad\" access=\"public\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(5, "/invoker/config/item[4]/@name", "invalid-item-name"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("itemsWithAValue")
	void checkGivesItemValueNotAllowedAtTheItemWhenAProtectedOrPrivateItemHasADefaultValue(String form,
			String changed, String path) {
		String file = example(ITEM_2, changed);

		assertThat(errorsOf(file)).containsExactly(new Found(5, path, "item-value-not-allowed"));
	}

	static Stream<Arguments> itemsWithAValue() {
		return Stream.of(
				arguments("a protected item",
						"    <item name=\"apiKey\" access=\"protected\" required=\"true\">default</item>",
						"/invoker/config/item[2]"),
				arguments("a private item", ITEM_2 + "<item name=\"region\" access=\"private\">eu</item>",
						"/invoker/config/item[3]"));
	}

	@ParameterizedTest(name = "required=\"{0}\"")
	@ValueSource(strings = { "true", "false" })
	void checkGivesItemRequiredNotAllowedAtTheRequiredFlagWhenAPrivateItemHasOne(String required) {
		String file = example(ITEM_2,
				ITEM_2 + "<item name=\"region\" access=\"private\" required=\"" + required + "\"/>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(5, "/invoker/config/item[3]/@required", "item-required-not-allowed"));
	}

	@Test
	void checkGivesBothErrorsWhenAPrivateItemHasADefaultValueAndARequiredFlag() {
		String file = example(ITEM_2, ITEM_2 + "<item name=\"region\" access=\"private\" required=\"true\">eu</item>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(
				new Found(5, "/invoker/config/item[3]/@required", "item-required-not-allowed"),
				new Found(5, "/invoker/config/item[3]", "item-value-not-allowed"));
	}

	/** The item is before the operation in the file, so its error comes first. */
	@Test
	void checkGivesBothErrorsInTheOrderOfTheFileWhenAnItemAndAnIdAreIncorrect() {
		String file = example(ITEM_2, "    <item name=\"apiKey\" access=\"protected\" required=\"true\">default</item>")
			.replace(OPERATION_2_TAG, "    <operation id=\"2createTicket\" name=\"Create a ticket\">");

		assertThat(errorsOf(file)).containsExactly(new Found(5, "/invoker/config/item[2]", "item-value-not-allowed"),
				new Found(28, OPERATION_2 + "/@id", "invalid-id"));
	}

	/**
	 * The file with a third operation on the line before the end tag of the operations, the line 39 of the example. The
	 * operation is correct except for its ID.
	 */
	private static String withOperation(String id, String file) {
		return file.replace(END_OF_OPERATIONS, "    <operation id=\"" + id + "\" name=\"Other\"><request method=\"GET\" "
				+ "url=\"{url}/other\"/><responses><response status=\"200\"/></responses></operation>\n"
				+ END_OF_OPERATIONS);
	}

}
