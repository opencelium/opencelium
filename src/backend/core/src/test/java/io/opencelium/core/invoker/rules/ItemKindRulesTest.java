package io.opencelium.core.invoker.rules;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each item that breaks a rule of its kind, with its line number, its element path and its error code.
 * An item has 1 of 3 kinds: an asked item is public or protected, a computed item is private and its text has
 * placeholders or none, and a step item is private and its text is 1 step reference.
 * <ul>
 * <li>A private item always has text; a text of only spaces and tabs is no text.</li>
 * <li>A public item has no placeholder and no step reference in its default value; an escaped brace <code>\{</code> is
 * a character. A protected item keeps its 1 error for any default value.</li>
 * <li>Only a computed item has {@code encode}.</li>
 * <li>Only a step item has {@code lifetime}: a whole number above 0, or a step reference to the step of its text.</li>
 * <li>A placeholder of a computed item is correct and names an item of the config.</li>
 * </ul>
 * Each test changes the example file of the authentication, which is valid, so that the file has exactly the errors of
 * the change, and each authentication step stays in use. A new item stands on the line of the item before it. An error
 * of the text has the path of the item, and an error of an attribute the path of the attribute. The error holds no
 * text of the item, because a text can hold a credential.
 */
class ItemKindRulesTest {

	private static final String CONFIG = "/invoker/config";

	private static final String URL_ITEM = "    <item name=\"url\" access=\"public\" required=\"true\"/>";

	private static final String USERNAME_ITEM = "    <item name=\"username\" access=\"protected\" required=\"true\"/>";

	private static final String PASSWORD_ITEM = "    <item name=\"password\" access=\"protected\" required=\"true\"/>";

	private static final String SESSION_ITEM =
			"    <item name=\"sessionID\" access=\"private\">{#method-A.body.$.sessionID}</item>";

	private static final String GROUP_ITEM =
			"    <item name=\"group\" access=\"private\">{#method-A.body.$.admin}</item>";

	private static final String TOKEN_ITEM = "    <item name=\"token\" access=\"private\" lifetime=\"3600\">"
			+ "{#method-B.header.$.Authorization}</item>";

	@ParameterizedTest(name = "{0}")
	@MethodSource("privateItemsWithoutText")
	void checkGivesMissingItemTextAtTheItemWhenAPrivateItemHasNoText(String form, String item) {
		String file = withItemAfterPassword(item);

		assertThat(errorsOf(file)).containsExactly(new Found(6, CONFIG + "/item[4]", "missing-item-text"));
	}

	static Stream<Arguments> privateItemsWithoutText() {
		return Stream.of(
				arguments("an empty element", "<item name=\"region\" access=\"private\"/>"),
				arguments("a start tag and an end tag", "<item name=\"region\" access=\"private\"></item>"),
				arguments("only spaces and a tab", "<item name=\"region\" access=\"private\">  \t </item>"),
				arguments("encode without a text", "<item name=\"region\" access=\"private\" encode=\"base64\"/>"),
				arguments("a lifetime without a text", "<item name=\"region\" access=\"private\" lifetime=\"60\"/>"));
	}

	/**
	 * 2 placeholders and 2 step references, each alone and in a longer text, and 2 incorrect placeholders: a public item
	 * has no placeholder at all, so an incorrect one has the same error.
	 */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{username}", "https://{username}.desk.example.com", "{#method-A.body.$.sessionID}",
			"https://desk.example.com/{#method-A.body.$.tenant}", "{user name}", "https://desk.example.com/{tenant" })
	void checkGivesItemReferenceNotAllowedAtTheItemWhenAPublicItemHasAPlaceholderOrAStepReference(String text) {
		String file = authentication(URL_ITEM, urlItem(text));

		assertThat(errorsOf(file)).containsExactly(new Found(4, CONFIG + "/item[1]", "item-reference-not-allowed"));
	}

	/** A protected item has no default value at all, so a placeholder in it gives no second error. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{password}", "{#method-A.body.$.sessionID}" })
	void checkGivesOnlyItemValueNotAllowedAtTheProtectedItemWhenAPublicAndAProtectedItemHaveTheSameReference(
			String text) {
		String file = changed(authentication(URL_ITEM, urlItem(text)), USERNAME_ITEM,
				"    <item name=\"username\" access=\"protected\" required=\"true\">" + text + "</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(4, CONFIG + "/item[1]", "item-reference-not-allowed"),
				new Found(5, CONFIG + "/item[2]", "item-value-not-allowed"));
	}

	/** <code>\{</code> gives the character of the brace, so only the new public item has a placeholder. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "https://desk.example.com/\\{tenant}", "\\{#method-A.body.$.sessionID}",
			"\\\\{username}" })
	void checkGivesItemReferenceNotAllowedOnlyAtTheOtherItemWhenAPublicItemHasAnEscapedBrace(String text) {
		String file = changed(authentication(URL_ITEM, urlItem(text)), PASSWORD_ITEM,
				PASSWORD_ITEM + "<item name=\"region\" access=\"public\">{url}</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(6, CONFIG + "/item[4]", "item-reference-not-allowed"));
	}

	/** Each item is of another kind than a computed item: a step item, a public item and a protected item. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("itemsWithEncode")
	void checkGivesEncodeNotAllowedAtTheEncodeWhenAnItemThatIsNoComputedItemHasEncode(String form, String item,
			String changed, int line, String path) {
		String file = authentication(item, changed);

		assertThat(errorsOf(file)).containsExactly(new Found(line, path, "encode-not-allowed"));
	}

	static Stream<Arguments> itemsWithEncode() {
		return Stream.of(
				arguments("a step item", TOKEN_ITEM, TOKEN_ITEM.replace("lifetime=", "encode=\"base64\" lifetime="), 9,
						CONFIG + "/item[6]/@encode"),
				arguments("a public item", URL_ITEM, URL_ITEM.replace("/>", " encode=\"base64\"/>"), 4,
						CONFIG + "/item[1]/@encode"),
				arguments("a protected item", USERNAME_ITEM, USERNAME_ITEM.replace("/>", " encode=\"base64\"/>"), 5,
						CONFIG + "/item[2]/@encode"));
	}

	/** A computed item with encode can have placeholders or none. */
	@Test
	void checkGivesEncodeNotAllowedOnlyAtTheStepItemWhenComputedItemsAlsoHaveEncode() {
		String file = changed(authentication(GROUP_ITEM, GROUP_ITEM
				+ "<item name=\"basicAuth\" access=\"private\" encode=\"base64\">{username}:{password}</item>"
				+ "<item name=\"realm\" access=\"private\" encode=\"base64\">desk</item>"),
				TOKEN_ITEM, TOKEN_ITEM.replace("lifetime=", "encode=\"base64\" lifetime="));

		assertThat(errorsOf(file)).containsExactly(new Found(9, CONFIG + "/item[8]/@encode", "encode-not-allowed"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("itemsWithLifetime")
	void checkGivesLifetimeNotAllowedAtTheLifetimeWhenAnItemThatIsNoStepItemHasALifetime(String form, String item,
			String changed, int line, String path) {
		String file = authentication(item, changed);

		assertThat(errorsOf(file)).containsExactly(new Found(line, path, "lifetime-not-allowed"));
	}

	static Stream<Arguments> itemsWithLifetime() {
		return Stream.of(
				arguments("a public item", URL_ITEM, URL_ITEM.replace("/>", " lifetime=\"60\"/>"), 4,
						CONFIG + "/item[1]/@lifetime"),
				arguments("a protected item", USERNAME_ITEM, USERNAME_ITEM.replace("/>", " lifetime=\"60\"/>"), 5,
						CONFIG + "/item[2]/@lifetime"),
				arguments("a computed item", PASSWORD_ITEM,
						PASSWORD_ITEM + "<item name=\"basicAuth\" access=\"private\" lifetime=\"60\">"
								+ "{username}:{password}</item>",
						6, CONFIG + "/item[4]/@lifetime"));
	}

	/**
	 * A lifetime that is no whole number from 1 to 2147483647 without a leading zero, and no correct step reference to
	 * the step of the text of the item, has only the error of the lifetime, also when it is an incorrect step
	 * reference: a reference to another step, a reference to a step that the file does not have, a reference without a
	 * closing brace, a reference with a path outside the dialect, and a reference with a text after it.
	 */
	@ParameterizedTest(name = "lifetime=\"{0}\"")
	@ValueSource(strings = { "0", "-5", "1.5", "60s", "abc", "", "{#method-A.body.$.expires_in}",
			"{#method-X.body.$.expires_in}", "{#method-B.body.$.expires_in", "{#method-B.body.$.}",
			"{#method-B.body.$.expires_in}s", "2147483648", "060" })
	void checkGivesOnlyInvalidLifetimeAtTheLifetimeWhenTheLifetimeIsNoWholeNumberAboveZeroAndNoReferenceToItsStep(
			String lifetime) {
		String file = authentication(TOKEN_ITEM, TOKEN_ITEM.replace("3600", lifetime));

		assertThat(errorsOf(file)).containsExactly(new Found(9, CONFIG + "/item[6]/@lifetime", "invalid-lifetime"));
	}

	/** The lifetime of the item {@code token} is correct: a whole number above 0, or a reference to its own step. */
	@ParameterizedTest(name = "lifetime=\"{0}\"")
	@ValueSource(strings = { "1", "2147483647", "{#method-B.body.$.expires_in}" })
	void checkGivesInvalidLifetimeOnlyAtTheIncorrectLifetimeWhenTheOtherStepItemHasACorrectLifetime(String lifetime) {
		String file = changed(authentication(TOKEN_ITEM, TOKEN_ITEM.replace("3600", lifetime)), SESSION_ITEM,
				SESSION_ITEM.replace("access=\"private\"", "access=\"private\" lifetime=\"0\""));

		assertThat(errorsOf(file)).containsExactly(new Found(7, CONFIG + "/item[4]/@lifetime", "invalid-lifetime"));
	}

	/** The text of the step item has its own error, so its lifetime, a correct reference to the same step, has none. */
	@Test
	void checkGivesOnlyExtraStepItemTextWhenTheTextOfAStepItemHasExtraTextAndItsLifetimeIsACorrectReference() {
		String file = authentication(TOKEN_ITEM, "    <item name=\"token\" access=\"private\" "
				+ "lifetime=\"{#method-B.body.$.expires_in}\">Bearer {#method-B.header.$.Authorization}</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(9, CONFIG + "/item[6]", "extra-step-item-text"));
	}

	@Test
	void checkGivesUnknownItemAtTheItemWhenAPlaceholderOfAComputedItemNamesNoItem() {
		String file = withItemAfterPassword(
				"<item name=\"basicAuth\" access=\"private\" encode=\"base64\">{username}:{secret}</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(6, CONFIG + "/item[4]", "unknown-item"));
	}

	@Test
	void checkGivesInvalidPlaceholderAtTheItemWhenAPlaceholderOfAComputedItemIsIncorrect() {
		String file = withItemAfterPassword(
				"<item name=\"basicAuth\" access=\"private\" encode=\"base64\">{username}:{pass word}</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(6, CONFIG + "/item[4]", "invalid-placeholder"));
	}

	/** @return the item {@code url} with the text as its default value, on the line 4 */
	private static String urlItem(String text) {
		return "    <item name=\"url\" access=\"public\" required=\"true\">" + text + "</item>";
	}

	/** @return the example file of the authentication with a fourth item on the line 6, after the item password */
	private static String withItemAfterPassword(String item) {
		return authentication(PASSWORD_ITEM, PASSWORD_ITEM + item);
	}

	/** @return the example file of the authentication with 1 part changed */
	private static String authentication(String part, String changed) {
		return changed(InvokerFiles.authenticationExample(), part, changed);
	}

}
