package io.opencelium.core.invoker.rules;

import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;

import static io.opencelium.core.invoker.check.InvokerCheckRun.authentication;
import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each item of a reference cycle: a chain of placeholders and step references from an item back to the
 * same item. A computed item refers to each item that its placeholders name, a step item refers to the authentication
 * step of its step reference, and an authentication step refers to each item that a placeholder of its request names.
 * A placeholder in a response of a step is no reference: the response gives no value to the request of the step.
 * <ul>
 * <li>Each item on a cycle has 1 error {@code reference-cycle} at the item, also when it is on 2 cycles. An
 * authentication step on a cycle has no error of its own: the error names the items.</li>
 * <li>An item that leads to a cycle, but is not on it, has no error.</li>
 * <li>A placeholder that names no item, or an incorrect placeholder, does not stop the search.</li>
 * <li>A step that uses its own step item, as a rotating refresh token does, is a cycle and stays refused.</li>
 * <li>When the text of a step item is not 1 correct step reference, the check cannot find the step of the item, so the
 * item refers to no step and is on no cycle through a step. The item has only the error of its text.</li>
 * <li>A text with an incorrect placeholder, and a request text of a step with a step reference, give no reference. A
 * cycle through such a text shows after the repair of the text, and the other cycles of the file stay named. A text
 * with a placeholder that names no item keeps its references.</li>
 * <li>The search finds a cycle of 100,000 items and walks a chain of 100,000 items without a stack overflow, and the
 * check result keeps the first 100 errors in the order of the file. The check of such a file ends in 10 seconds, so a
 * search whose time grows faster than the items and the references fails.</li>
 * </ul>
 * Each test changes the example file of the authentication, which is valid, so that the file has exactly the errors of
 * the change, and each authentication step stays in use. A new item stands on the line of the item before it, unless
 * the test says otherwise. The error holds no text of an item.
 */
class ReferenceCycleRulesTest {

	private static final String CONFIG = "/invoker/config";

	private static final String CYCLE = "reference-cycle";

	/** The item {@code password}, on the line 6: the last asked item. */
	private static final String PASSWORD_ITEM = "    <item name=\"password\" access=\"protected\" required=\"true\"/>";

	/** The item {@code token}, on the line 9: the step item of the step {@code method-B}, item 6. */
	private static final String TOKEN_ITEM = "    <item name=\"token\" access=\"private\" lifetime=\"3600\">"
			+ "{#method-B.header.$.Authorization}</item>";

	/** The first field of the step {@code method-A}, on the line 15. */
	private static final String STEP_1_FIELD = "<field name=\"username\">{username}</field>";

	/** The request of the step {@code method-B}, on the line 22, and the start of its header, on the line 23. */
	private static final String STEP_2_REQUEST = "      <request method=\"POST\" url=\"{url}/oauth2/token\">\n"
			+ "        <headers><header name=\"sessionID\">";

	/** The header of the step {@code method-B}, on the line 23. */
	private static final String STEP_2_HEADER = "<header name=\"sessionID\">{sessionID}</header>";

	/** The field of the step {@code method-B}, on the line 24. */
	private static final String STEP_2_FIELD = "<field name=\"grant_type\">{group}</field>";

	/** The start tag of the response of the step {@code method-B}, on the line 26, before its error condition. */
	private static final String STEP_2_RESPONSE = "<response status=\"200\"><errorIf";

	/** The end tag of the authentication, on the line 28. */
	private static final String AUTHENTICATION_END = "  </authentication>";

	/** The number of items of the long chains: the size that the search must take without a stack overflow. */
	private static final int CHAIN = 100_000;

	/**
	 * The longest time for the check of a file with {@value #CHAIN} items. The check runs in another thread, so the
	 * test also ends when the search never ends.
	 */
	private static final Duration SEARCH_TIME_LIMIT = Duration.ofSeconds(10);

	/** The text of the item names itself, alone, with other text, or with another placeholder. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{loop}", "Basic {loop}", "{username}:{loop}" })
	void checkGivesReferenceCycleAtTheItemWhenAComputedItemNamesItself(String text) {
		String file = withItemsAfterPassword("<item name=\"loop\" access=\"private\">" + text + "</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(6, item(4), CYCLE));
	}

	/**
	 * The step {@code method-B} uses the item {@code token} in a part of its request, and {@code token} is a step item
	 * of {@code method-B}. In the first form, the header of {@code method-B} is {@code {token}}.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("stepTextsThatUseTheToken")
	void checkGivesReferenceCycleAtTheStepItemWhenTheStepOfTheStepItemUsesIt(String form, String part,
			String changed) {
		String file = authentication(part, changed);

		assertThat(errorsOf(file)).containsExactly(new Found(9, item(6), CYCLE));
	}

	static Stream<Arguments> stepTextsThatUseTheToken() {
		return Stream.of(
				arguments("the header of the step", STEP_2_HEADER, "<header name=\"sessionID\">{token}</header>"),
				arguments("a field of the step", STEP_2_FIELD, "<field name=\"grant_type\">{token}</field>"),
				arguments("a child field of an object field of the step", STEP_2_FIELD,
						STEP_2_FIELD + "<field name=\"client\" type=\"object\"><field name=\"secret\" "
								+ "type=\"string\">{token}</field></field>"),
				arguments("a field of the items of an array field of the step", STEP_2_FIELD,
						STEP_2_FIELD + "<field name=\"rows\" type=\"array\"><items type=\"object\"><field "
								+ "name=\"secret\" type=\"string\">{token}</field></items></field>"),
				arguments("the URL of the step", STEP_2_REQUEST,
						STEP_2_REQUEST.replace("{url}/oauth2/token", "{url}/oauth2/{token}")),
				arguments("the default value of a parameter of the step", STEP_2_REQUEST,
						STEP_2_REQUEST.replace("\">\n", "\"><params><param name=\"t\" in=\"query\">{token}</param>"
								+ "</params>\n")));
	}

	/**
	 * A response header of the step {@code method-B} names {@code token}, a step item of {@code method-B}: the
	 * response is no part of the request, so {@code token} is on no cycle. Only the item {@code loop}, which names
	 * itself, has the error.
	 */
	@Test
	void checkGivesNoReferenceCycleAtTheStepItemWhenOnlyAResponseOfItsStepNamesIt() {
		String file = changed(withItemsAfterPassword("<item name=\"loop\" access=\"private\">{loop}</item>"),
				STEP_2_RESPONSE,
				"<response status=\"200\"><headers><header name=\"X-Token\">{token}</header></headers><errorIf");

		assertThat(errorsOf(file)).containsExactly(new Found(6, item(4), CYCLE));
	}

	/**
	 * The text of the item {@code loop} names itself, but an incorrect placeholder follows, so it gives no reference.
	 * The item {@code other}, which names itself, shows that the text does not stop the search for the other cycles.
	 */
	@Test
	void checkGivesInvalidPlaceholderAndOnlyTheOtherReferenceCycleWhenTheTextThatNamesItselfHasAnIncorrectPlaceholder() {
		String file = withItemsAfterPassword("<item name=\"loop\" access=\"private\">{loop}{bad name}</item>",
				"<item name=\"other\" access=\"private\">{other}</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(6, item(4), "invalid-placeholder"),
				new Found(6, item(5), CYCLE));
	}

	/**
	 * The header of the step {@code method-B} names {@code token}, a step item of {@code method-B}, but the header also
	 * has a step reference, which a request text may not have. So the header gives no reference, and {@code token} is
	 * on no cycle. The item {@code other}, which names itself, shows that the header does not stop the search for the
	 * other cycles.
	 */
	@Test
	void checkGivesStepReferenceNotAllowedAndOnlyTheOtherReferenceCycleWhenTheClosingHeaderHasAStepReference() {
		String file = changed(withItemsAfterPassword("<item name=\"other\" access=\"private\">{other}</item>"),
				STEP_2_HEADER, "<header name=\"sessionID\">{token}{#method-B.header.$.x}</header>");

		assertThat(errorsOf(file)).containsExactly(new Found(6, item(4), CYCLE), new Found(23,
				"/invoker/authentication/operation[2]/request/headers/header[1]", "step-reference-not-allowed"));
	}

	/**
	 * The step {@code method-B} uses {@code bearer}, {@code bearer} names {@code auth}, {@code auth} names
	 * {@code token}, and {@code token} is a step item of {@code method-B}. The items {@code sessionID} and
	 * {@code group}, which {@code method-B} also uses, lead out of the cycle.
	 */
	@Test
	void checkGivesReferenceCycleAtEachItemWhenAChainOfComputedItemsGoesThroughAStepBackToTheFirstItem() {
		String file = changed(authentication(TOKEN_ITEM, TOKEN_ITEM
				+ "<item name=\"bearer\" access=\"private\">Bearer {auth}</item>"
				+ "<item name=\"auth\" access=\"private\">{token}</item>"), STEP_2_HEADER,
				STEP_2_HEADER + "<header name=\"Authorization\">{bearer}</header>");

		assertThat(errorsOf(file)).containsExactly(new Found(9, item(6), CYCLE), new Found(9, item(7), CYCLE),
				new Found(9, item(8), CYCLE));
	}

	/**
	 * The item {@code outer} names {@code loop}, which names itself, and the step {@code method-A} uses {@code outer}:
	 * {@code outer}, the step and the step items of the step lead to the cycle, but they are not on it.
	 */
	@Test
	void checkGivesReferenceCycleOnlyAtTheItemsOfTheCycleWhenOtherItemsLeadToTheCycle() {
		String file = changed(
				withItemsAfterPassword("<item name=\"loop\" access=\"private\">{loop}</item>",
						"<item name=\"outer\" access=\"private\">x{loop}</item>"),
				STEP_1_FIELD, STEP_1_FIELD + "<field name=\"realm\">{outer}</field>");

		assertThat(errorsOf(file)).containsExactly(new Found(6, item(4), CYCLE));
	}

	/**
	 * The step {@code method-B} uses the item {@code token}, but the text of {@code token} has a text before its step
	 * reference. So the item refers to no step, and it has only the error of its text. The new item {@code loop}, which
	 * names itself, keeps its error: the broken text hides no other cycle.
	 */
	@Test
	void checkGivesExtraStepItemTextAndOnlyTheOtherReferenceCycleWhenTheStepItemOfACycleHasNoCorrectStepReference() {
		String file = changed(
				changed(withItemsAfterPassword("<item name=\"loop\" access=\"private\">{loop}</item>"), TOKEN_ITEM,
						TOKEN_ITEM.replace("{#method-B", "Bearer {#method-B")),
				STEP_2_HEADER, "<header name=\"sessionID\">{token}</header>");

		assertThat(errorsOf(file)).containsExactly(new Found(6, item(4), CYCLE),
				new Found(9, item(7), "extra-step-item-text"));
	}

	/**
	 * The step {@code method-A} uses {@code token}, a step item of {@code method-B}, and {@code method-B} uses
	 * {@code sessionID} and {@code group}, the step items of {@code method-A}. So the 3 step items are on cycles
	 * through the 2 steps, and the asked items that {@code method-A} uses lead out of them.
	 */
	@Test
	void checkGivesReferenceCycleAtEachStepItemWhenTheCycleGoesThroughTwoAuthenticationSteps() {
		String file = authentication(STEP_1_FIELD, "<field name=\"username\">{token}</field>");

		assertThat(errorsOf(file)).containsExactly(new Found(7, item(4), CYCLE), new Found(8, item(5), CYCLE),
				new Found(9, item(6), CYCLE));
	}

	/**
	 * The item {@code shared} names {@code left} and {@code right}, and each of them names {@code shared}. So the 2
	 * cycles have the item {@code shared} in common, and it has 1 error, not 1 for each cycle.
	 */
	@Test
	void checkGivesOneReferenceCycleAtEachItemWhenTwoCyclesShareAnItem() {
		String file = withItemsAfterPassword("<item name=\"shared\" access=\"private\">{left}{right}</item>",
				"<item name=\"left\" access=\"private\">{shared}</item>",
				"<item name=\"right\" access=\"private\">x{shared}</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(6, item(4), CYCLE), new Found(6, item(5), CYCLE),
				new Found(6, item(6), CYCLE));
	}

	/**
	 * A rotating refresh token: the step {@code method-C} refreshes the token with the item {@code refreshToken}, and
	 * {@code refreshToken} is a step item of {@code method-C}. The step is on the line 28.
	 */
	@Test
	void checkGivesReferenceCycleAtTheRefreshTokenWhenTheStepThatRefreshesTheTokenUsesItsOwnResult() {
		String file = changed(authentication(TOKEN_ITEM, TOKEN_ITEM
				+ "<item name=\"refreshToken\" access=\"private\">{#method-C.body.$.refresh_token}</item>"),
				AUTHENTICATION_END, "    <operation id=\"method-C\"><request method=\"POST\" url=\"{url}/oauth2/token\">"
						+ "<body contentType=\"application/x-www-form-urlencoded\">"
						+ "<field name=\"refresh_token\">{refreshToken}</field></body></request>"
						+ "<responses><response status=\"200\"/></responses></operation>\n" + AUTHENTICATION_END);

		assertThat(errorsOf(file)).containsExactly(new Found(9, item(7), CYCLE));
	}

	/** The item {@code open} names the item {@code nobody}, which the config does not have, and the item {@code back}. */
	@Test
	void checkGivesUnknownItemAndReferenceCycleWhenAnItemOfTheCycleAlsoNamesNoItem() {
		String file = withItemsAfterPassword("<item name=\"open\" access=\"private\">{nobody}{back}</item>",
				"<item name=\"back\" access=\"private\">{open}</item>");

		assertThat(errorsOf(file)).containsExactlyInAnyOrder(new Found(6, item(4), "unknown-item"),
				new Found(6, item(4), CYCLE), new Found(6, item(5), CYCLE));
	}

	/** The item {@code broken} has an incorrect placeholder, and the item {@code loop} after it names itself. */
	@Test
	void checkGivesInvalidPlaceholderAndReferenceCycleWhenAnotherItemHasAnIncorrectPlaceholder() {
		String file = withItemsAfterPassword("<item name=\"broken\" access=\"private\">{bad name}</item>",
				"<item name=\"loop\" access=\"private\">{loop}</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(6, item(4), "invalid-placeholder"),
				new Found(6, item(5), CYCLE));
	}

	/**
	 * Each item names the next item, and the last item names the first, so each of the 100,000 items is on the cycle.
	 * Each item stands on its own line, from the line 7, and the check result keeps the first 100 errors.
	 */
	@Test
	void checkGivesTheFirst100ReferenceCyclesInTheOrderOfTheFileWhenACycleHas100000Items() {
		String[] items = IntStream.range(0, CHAIN)
			.mapToObj(i -> "\n    <item name=\"c" + i + "\" access=\"private\">{c" + ((i + 1) % CHAIN) + "}</item>")
			.toArray(String[]::new);
		String file = authentication(PASSWORD_ITEM, PASSWORD_ITEM + String.join("", items));

		List<Found> errors = assertTimeoutPreemptively(SEARCH_TIME_LIMIT, () -> errorsOf(file));

		List<Found> expected = IntStream.range(0, 100).mapToObj(i -> new Found(7 + i, item(4 + i), CYCLE)).toList();
		assertThat(errors).containsExactlyElementsOf(expected);
	}

	/**
	 * Each of 100,000 items names the next item, and the last item names the item {@code loop}, which names itself.
	 * The chain leads to the cycle, but only {@code loop} is on it. The item {@code loop} is on the line 7, and each
	 * item of the chain stands on its own line after it.
	 */
	@Test
	void checkGivesReferenceCycleOnlyAtTheItemThatNamesItselfWhenAChainOf100000ItemsLeadsToIt() {
		StringBuilder items = new StringBuilder("\n    <item name=\"loop\" access=\"private\">{loop}</item>");
		for (int i = 0; i < CHAIN; i++) {
			String next = i == CHAIN - 1 ? "loop" : "c" + (i + 1);
			items.append("\n    <item name=\"c").append(i).append("\" access=\"private\">{").append(next)
				.append("}</item>");
		}
		String file = authentication(PASSWORD_ITEM, PASSWORD_ITEM + items);

		List<Found> errors = assertTimeoutPreemptively(SEARCH_TIME_LIMIT, () -> errorsOf(file));

		assertThat(errors).containsExactly(new Found(7, item(4), CYCLE));
	}

	/** @return the element path of the item at the position, from 1 */
	private static String item(int position) {
		return CONFIG + "/item[" + position + "]";
	}

	/** @return the example file of the authentication with the items after the item password, on the line 6 */
	private static String withItemsAfterPassword(String... items) {
		return authentication(PASSWORD_ITEM, PASSWORD_ITEM + String.join("", items));
	}

}
