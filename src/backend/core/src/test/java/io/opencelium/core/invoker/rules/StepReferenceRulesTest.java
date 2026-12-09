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
import static io.opencelium.core.invoker.check.InvokerCheckRun.example;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each incorrect step reference {@code {#stepId.path}} with its line number, its element path and its
 * error code:
 * <ul>
 * <li>A step reference occurs only in the text of a step item and in a {@code lifetime}. In a request text of an
 * operation or of an authentication step it is an error, also when it is incomplete, and also after a placeholder that
 * names no item. An opening brace that a backslash escapes starts no step reference.</li>
 * <li>The step ID names an authentication step of the file; the ID of an operation is no step ID.</li>
 * <li>The text of a step item is its step reference and no other character. The reference ends at the brace that
 * closes its opening brace, and a brace in a quoted text of the path does not count.</li>
 * <li>A step reference has a closing brace, a step ID and a path, and the path is in the path dialect.</li>
 * </ul>
 * Each test changes the example file of the authentication, which is valid, so that the file has exactly the error of
 * the change, and each authentication step stays in use. An error of an item has the path of the item, and an error of
 * a request text the path of its element or of its attribute. The error holds no part of the text.
 */
class StepReferenceRulesTest {

	private static final String STEP_1 = "/invoker/authentication/operation[1]";

	private static final String STEP_2 = "/invoker/authentication/operation[2]";

	private static final String OPERATION = "/invoker/operations/operation[1]";

	private static final String SESSION_ITEM =
			"    <item name=\"sessionID\" access=\"private\">{#method-A.body.$.sessionID}</item>";

	private static final String TOKEN_ITEM = "    <item name=\"token\" access=\"private\" lifetime=\"3600\">"
			+ "{#method-B.header.$.Authorization}</item>";

	private static final String STEP_2_REQUEST = "      <request method=\"POST\" url=\"{url}/oauth2/token\">\n"
			+ "        <headers><header name=\"sessionID\">";

	private static final String STEP_2_HEADER = "<header name=\"sessionID\">{sessionID}</header>";

	private static final String STEP_2_FIELD = "<field name=\"grant_type\">{group}</field>";

	private static final String OPERATION_REQUEST = "      <request method=\"GET\" url=\"{url}/users\">";

	private static final String OPERATION_HEADER = "<header name=\"Authorization\">{token}</header>";

	@ParameterizedTest(name = "{0}")
	@MethodSource("requestTextsWithAStepReference")
	void checkGivesStepReferenceNotAllowedAtTheTextWhenARequestTextHasAStepReference(String form, String file,
			int line, String path) {
		assertThat(errorsOf(file)).containsExactly(new Found(line, path, "step-reference-not-allowed"));
	}

	static Stream<Arguments> requestTextsWithAStepReference() {
		return Stream.of(
				arguments("the URL of an operation",
						authentication(OPERATION_REQUEST,
								OPERATION_REQUEST.replace("{url}/users", "{url}/{#method-B.body.$.tenant}/users")),
						31, OPERATION + "/request/@url"),
				arguments("a header of an operation",
						authentication(OPERATION_HEADER,
								"<header name=\"Authorization\">{#method-B.header.$.Authorization}</header>"),
						32, OPERATION + "/request/headers/header[1]"),
				arguments("the default value of a parameter of an operation",
						authentication(OPERATION_REQUEST, OPERATION_REQUEST + "<params><param name=\"group\" "
								+ "in=\"query\" type=\"string\">{#method-A.body.$.admin}</param></params>"),
						31, OPERATION + "/request/params/param[1]"),
				arguments("the URL of an authentication step",
						authentication(STEP_2_REQUEST,
								STEP_2_REQUEST.replace("{url}/oauth2/token", "{#method-A.body.$.host}/oauth2/token")),
						22, STEP_2 + "/request/@url"),
				arguments("a header of an authentication step",
						authentication(STEP_2_HEADER,
								"<header name=\"sessionID\">{#method-A.body.$.sessionID}</header>"),
						23, STEP_2 + "/request/headers/header[1]"),
				arguments("the default value of a field of an authentication step",
						authentication(STEP_2_FIELD, "<field name=\"grant_type\">{#method-A.body.$.admin}</field>"),
						24, STEP_2 + "/request/body/field[1]"),
				arguments("a step reference without a path in a header",
						authentication(OPERATION_HEADER, "<header name=\"Authorization\">{#token}</header>"), 32,
						OPERATION + "/request/headers/header[1]"),
				arguments("a step reference after a placeholder that names no item",
						authentication(OPERATION_HEADER,
								"<header name=\"Authorization\">{bearer}{#method-B.header.$.Authorization}</header>"),
						32, OPERATION + "/request/headers/header[1]"),
				arguments("a step reference without a path in the integer default value of a field",
						example("<field name=\"priority\" type=\"integer\">3</field>",
								"<field name=\"priority\" type=\"integer\">{#token}</field>"),
						32, "/invoker/operations/operation[2]/request/body/field[2]"));
	}

	/** <code>\{</code> gives the character of the brace, so only the URL has a step reference. */
	@Test
	void checkGivesStepReferenceNotAllowedOnlyAtTheUrlWhenTheHeaderHasAnEscapedStepReference() {
		String file = changed(
				authentication(OPERATION_HEADER,
						"<header name=\"Authorization\">\\{#method-B.header.$.Authorization}</header>"),
				OPERATION_REQUEST, OPERATION_REQUEST.replace("{url}/users", "{url}/{#method-B.body.$.tenant}/users"));

		assertThat(errorsOf(file))
			.containsExactly(new Found(31, OPERATION + "/request/@url", "step-reference-not-allowed"));
	}

	/** The second step ID is the ID of the operation, which is no authentication step. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{#method-X.body.$.sessionID}", "{#getUsers.body.$.sessionID}" })
	void checkGivesUnknownStepAtTheItemWhenTheStepIdNamesNoAuthenticationStep(String text) {
		String file = authentication(SESSION_ITEM, sessionItem(text));

		assertThat(errorsOf(file)).containsExactly(new Found(7, "/invoker/config/item[4]", "unknown-step"));
	}

	/** A text before the step reference, as in the value of an Authorization header. */
	@Test
	void checkGivesExtraStepItemTextAtTheItemWhenTheStepItemHasATextBeforeItsStepReference() {
		String file = authentication(TOKEN_ITEM,
				TOKEN_ITEM.replace("{#method-B.header.$.Authorization}", "Bearer {#method-B.header.$.Authorization}"));

		assertThat(errorsOf(file)).containsExactly(new Found(9, "/invoker/config/item[6]", "extra-step-item-text"));
	}

	/** The reference ends at the brace that closes its opening brace, so each text has more after it. */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{#method-A.body.$.sessionID}{#method-A.body.$.admin}", "{#method-A.body.$.sessionID} ",
			"{#method-A.body.$.sessionID}}", "{#method-A.body.$.sessionID}/{username}",
			"{#method-A.body.$['a}b']}x" })
	void checkGivesExtraStepItemTextAtTheItemWhenTheStepItemHasATextAfterItsStepReference(String text) {
		String file = authentication(SESSION_ITEM, sessionItem(text));

		assertThat(errorsOf(file)).containsExactly(new Found(7, "/invoker/config/item[4]", "extra-step-item-text"));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("incompleteStepReferences")
	void checkGivesInvalidStepReferenceAtTheItemWhenTheStepReferenceHasNoClosingBraceNoStepIdOrNoPath(String form,
			String text) {
		String file = authentication(SESSION_ITEM, sessionItem(text));

		assertThat(errorsOf(file)).containsExactly(new Found(7, "/invoker/config/item[4]", "invalid-step-reference"));
	}

	static Stream<Arguments> incompleteStepReferences() {
		return Stream.of(
				arguments("no closing brace", "{#method-A.body.$.sessionID"),
				arguments("a quoted text without an end", "{#method-A.body.$['a}"),
				arguments("an opening brace of a filter without its closing brace",
						"{#method-A.body.$[?(@.a == {\"b\":1)]}"),
				arguments("no step ID", "{#.body.$.sessionID}"),
				arguments("no step ID and no path", "{#}"),
				arguments("no dot and no path", "{#method-A}"),
				arguments("no path after the dot", "{#method-A.}"));
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{#method-A.body.$[?(@.a =~ /x/)]}", "{#method-A.response.$.sessionID}",
			"{#method-A.body.$.}", "{#method-A.body.$sessionID}" })
	void checkGivesInvalidPathAtTheItemWhenThePathOfTheStepReferenceIsOutsideTheDialect(String text) {
		String file = authentication(SESSION_ITEM, sessionItem(text));

		assertThat(errorsOf(file)).containsExactly(new Found(7, "/invoker/config/item[4]", "invalid-path"));
	}

	/**
	 * A brace in a quoted text of the path, or a brace that closes a brace of the path, does not end the reference, so
	 * the item {@code sessionID} is correct and only the item {@code token} has more text than its reference.
	 */
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "{#method-A.body.$['a}b']}", "{#method-A.body.$[?(@.a == '}')]}",
			"{#method-A.body.$[\"a{b\"]}", "{#method-A.body.$['it\\'s}']}", "{#method-A.body.$[?(@.a == {\"b\":1})]}" })
	void checkGivesExtraStepItemTextOnlyAtTheOtherItemWhenAStepItemHasBracesInThePathOfItsReference(String text) {
		String file = changed(authentication(SESSION_ITEM, sessionItem(text)), TOKEN_ITEM,
				TOKEN_ITEM.replace("{#method-B.header.$.Authorization}", "Bearer {#method-B.header.$.Authorization}"));

		assertThat(errorsOf(file)).containsExactly(new Found(9, "/invoker/config/item[6]", "extra-step-item-text"));
	}

	/** @return the item {@code sessionID} with the text, on the line 7 */
	private static String sessionItem(String text) {
		return "    <item name=\"sessionID\" access=\"private\">" + text + "</item>";
	}

	/** @return the example file of the authentication with 1 part changed */
	private static String authentication(String part, String changed) {
		return changed(InvokerFiles.authenticationExample(), part, changed);
	}

}
