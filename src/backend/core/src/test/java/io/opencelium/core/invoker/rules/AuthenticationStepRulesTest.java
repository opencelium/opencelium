package io.opencelium.core.invoker.rules;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;

import static io.opencelium.core.invoker.check.InvokerCheckRun.authentication;
import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * The check names each authentication step that is not in use and each step ID that is also an operation ID:
 * <ul>
 * <li>An authentication step runs only when an operation uses 1 of its step items, so a step that no step item names
 * has the error {@code unused-step} at the step. Only the step reference in the text of a step item names a step: a
 * {@code lifetime} that refers to the step, or a step reference in a request text, does not. A step ID names a step in
 * the same case.</li>
 * <li>When the text of a step item is not 1 correct step reference, the check cannot find the step of the item. Then
 * the file has no error {@code unused-step} at all, and the error of the text tells the user to repair the text
 * first. Each other error of the file, for example {@code step-id-in-use}, stays.</li>
 * <li>The ID of an authentication step is not the ID of an operation in {@code operations}. The IDs are compared in
 * the same case, as the duplicate IDs of the operations are. The error {@code step-id-in-use} is at the attribute
 * {@code id} of the step; the operation has no error.</li>
 * </ul>
 * Each test changes the example file of the authentication, which is valid, so that the file has exactly the errors of
 * the change. A new step stands on the line 28, before the end tag of the authentication, so each line after it moves
 * 1 line down.
 */
class AuthenticationStepRulesTest {

	private static final String STEP_1 = "/invoker/authentication/operation[1]";

	private static final String STEP_2 = "/invoker/authentication/operation[2]";

	private static final String STEP_3 = "/invoker/authentication/operation[3]";

	private static final String STEP_4 = "/invoker/authentication/operation[4]";

	/** The text of the item {@code token}: a correct step reference to the step {@code method-B}. */
	private static final String TOKEN_TEXT = "{#method-B.header.$.Authorization}";

	/** The item {@code token}, on the line 9: the step item of the step {@code method-B}, item 6. */
	private static final String TOKEN_ITEM = "    <item name=\"token\" access=\"private\" lifetime=\"3600\">"
			+ "{#method-B.header.$.Authorization}</item>";

	/** The end tag of the authentication, on the line 28. */
	private static final String AUTHENTICATION_END = "  </authentication>";

	/** The header of the operation {@code getUsers}, on the line 32. */
	private static final String OPERATION_HEADER = "<header name=\"Authorization\">{token}</header>";

	/** The start tag of the operations, on the line 29. */
	private static final String OPERATIONS = "  <operations test=\"getUsers\">";

	/** The start tag of the operation {@code getUsers}, on the line 30. */
	private static final String OPERATION = "    <operation id=\"getUsers\" name=\"Get users\">";

	/** The end tag of the operations, on the line 36. */
	private static final String OPERATIONS_END = "  </operations>";

	/**
	 * The text of the item {@code token}, the only step item of the step {@code method-B}, is no correct step
	 * reference, and the new step {@code method-C} is named by no item. The check cannot find the step of the item, so
	 * it gives no {@code unused-step}, neither at {@code method-B} nor at {@code method-C}. A new operation on the line
	 * 37 also has the ID {@code method-C}: the broken text hides only the unused steps, so the step keeps the error
	 * {@code step-id-in-use}.
	 */
	@ParameterizedTest(name = "{0}")
	@MethodSource("brokenTokenTexts")
	void checkGivesTheErrorOfTheTextAndStepIdInUseButNoUnusedStepWhenAStepItemHasNoCorrectStepReference(String form,
			String text, String code) {
		String file = changed(changed(withSteps(step("method-C")), TOKEN_ITEM, TOKEN_ITEM.replace(TOKEN_TEXT, text)),
				OPERATIONS_END, operation("method-C") + "\n" + OPERATIONS_END);

		assertThat(errorsOf(file)).containsExactly(new Found(9, "/invoker/config/item[6]", code),
				new Found(28, STEP_3 + "/@id", "step-id-in-use"));
	}

	static Stream<Arguments> brokenTokenTexts() {
		return Stream.of(
				arguments("a text before the step reference", "Bearer " + TOKEN_TEXT, "extra-step-item-text"),
				arguments("a step reference without a closing brace", "{#method-B.header.$.Authorization",
						"invalid-step-reference"),
				arguments("a path outside the dialect", "{#method-B.response.$.Authorization}", "invalid-path"));
	}

	/**
	 * The text of the item {@code token} has an incorrect placeholder before its step reference. The check reads the
	 * text up to the incorrect placeholder, so the item counts as a computed item until its placeholder is repaired. A
	 * computed item names no step, and the file has no step item with a broken text, so the step {@code method-B}, on
	 * the line 21, is unused. The item has no lifetime, which a computed item may not have, so that the file has
	 * exactly these 2 errors.
	 */
	@Test
	void checkGivesInvalidPlaceholderAndUnusedStepWhenAnIncorrectPlaceholderStandsBeforeTheStepReferenceOfTheItem() {
		String file = authentication(TOKEN_ITEM,
				"    <item name=\"token\" access=\"private\">{a b}" + TOKEN_TEXT + "</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(9, "/invoker/config/item[6]", "invalid-placeholder"),
				new Found(21, STEP_2, "unused-step"));
	}

	/** A step {@code method-C} that no item names. */
	@Test
	void checkGivesUnusedStepAtTheStepWhenNoStepItemNamesTheStep() {
		String file = withSteps(step("method-C"));

		assertThat(errorsOf(file)).containsExactly(new Found(28, STEP_3, "unused-step"));
	}

	@Test
	void checkGivesUnusedStepAtEachStepWhenTwoStepsAreNamedByNoStepItem() {
		String file = withSteps(step("method-C"), step("method-D"));

		assertThat(errorsOf(file)).containsExactly(new Found(28, STEP_3, "unused-step"),
				new Found(29, STEP_4, "unused-step"));
	}

	/**
	 * The lifetime of the item {@code token} refers to the step {@code method-C}, which is not the step of its text, so
	 * the lifetime is incorrect and it does not name the step.
	 */
	@Test
	void checkGivesInvalidLifetimeAndUnusedStepWhenOnlyTheLifetimeOfAStepItemRefersToTheStep() {
		String file = changed(withSteps(step("method-C")), TOKEN_ITEM,
				TOKEN_ITEM.replace("3600", "{#method-C.body.$.expires_in}"));

		assertThat(errorsOf(file)).containsExactly(new Found(9, "/invoker/config/item[6]/@lifetime", "invalid-lifetime"),
				new Found(28, STEP_3, "unused-step"));
	}

	/** The header of the operation has a step reference to the step, which is not allowed in a request text. */
	@Test
	void checkGivesUnusedStepAndStepReferenceNotAllowedWhenOnlyARequestTextRefersToTheStep() {
		String file = changed(withSteps(step("method-C")), OPERATION_HEADER,
				"<header name=\"Authorization\">{#method-C.header.$.Authorization}</header>");

		assertThat(errorsOf(file)).containsExactly(new Found(28, STEP_3, "unused-step"),
				new Found(33, "/invoker/operations/operation[1]/request/headers/header[1]",
						"step-reference-not-allowed"));
	}

	/** The new step item names {@code Method-C}, and the step ID is {@code method-C}. */
	@Test
	void checkGivesUnknownStepAndUnusedStepWhenTheStepItemNamesTheStepInAnotherCase() {
		String file = changed(withSteps(step("method-C")), TOKEN_ITEM,
				TOKEN_ITEM + "<item name=\"status\" access=\"private\">{#Method-C.body.$.status}</item>");

		assertThat(errorsOf(file)).containsExactly(new Found(9, "/invoker/config/item[7]", "unknown-step"),
				new Found(28, STEP_3, "unused-step"));
	}

	/** The test operation has the ID {@code method-A}, the ID of the first step. */
	@Test
	void checkGivesStepIdInUseAtTheIdOfTheStepWhenTheTestOperationHasTheIdOfTheStep() {
		String file = changed(authentication(OPERATIONS, "  <operations test=\"method-A\">"), OPERATION,
				OPERATION.replace("getUsers", "method-A"));

		assertThat(errorsOf(file)).containsExactly(new Found(12, STEP_1 + "/@id", "step-id-in-use"));
	}

	/**
	 * 2 new operations on the line 36: {@code method-B}, the ID of the second step, and {@code Method-A}, the ID of the
	 * first step in another case, which is another ID.
	 */
	@Test
	void checkGivesStepIdInUseOnlyAtTheStepWithTheSameIdWhenOperationsHaveAStepIdInTheSameCaseAndInAnotherCase() {
		String file = authentication(OPERATIONS_END,
				operation("method-B") + operation("Method-A") + "\n" + OPERATIONS_END);

		assertThat(errorsOf(file)).containsExactly(new Found(21, STEP_2 + "/@id", "step-id-in-use"));
	}

	/** @return the example file of the authentication with the steps on their own lines, from the line 28 */
	private static String withSteps(String... steps) {
		return authentication(AUTHENTICATION_END, String.join("", steps) + AUTHENTICATION_END);
	}

	/** @return an authentication step with the ID on 1 line, which keeps each rule of an operation and needs no input */
	private static String step(String id) {
		return "    <operation id=\"" + id + "\"><request method=\"POST\" url=\"{url}/oauth2/revoke\"/>"
				+ "<responses><response status=\"200\"/></responses></operation>\n";
	}

	/** @return an operation with the ID on the line of the operation before it, which keeps each rule */
	private static String operation(String id) {
		return "<operation id=\"" + id + "\" name=\"Get " + id + "\"><request method=\"GET\" url=\"{url}/" + id
				+ "\"/><responses><response status=\"200\"/></responses></operation>";
	}

}
