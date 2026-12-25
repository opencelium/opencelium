package io.opencelium.core.invoker.rules;

import org.junit.jupiter.api.Test;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static io.opencelium.core.invoker.check.InvokerCheckRun.changed;
import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * An authentication step follows each rule of an operation, so each rule set of an operation also examines each step:
 * the IDs, the placeholders and the URL, the parameters, the headers, the body, the fields, the responses and the error
 * conditions. The error of a step has the element path below {@code /invoker/authentication}.
 * <p>
 * Each test changes 1 part of the example file of the authentication, which is valid, so that the file has exactly the
 * error of that part. The lines are the lines of that file: the first step on the lines 12 to 20, and the second step
 * on the lines 21 to 27.
 */
class AuthenticationStepCheckTest {

	private static final String STEP_1 = "/invoker/authentication/operation[1]";

	private static final String STEP_2 = "/invoker/authentication/operation[2]";

	private static final String STEP_1_REQUEST = "    <operation id=\"method-A\">\n"
			+ "      <request method=\"POST\" url=\"{url}/oauth2/token\">";

	private static final String STEP_2_HEADER = "<header name=\"sessionID\">{sessionID}</header>";

	private static final String STEP_2_FIELD = "<field name=\"grant_type\">{group}</field>";

	@Test
	void checkGivesNoErrorWhenEachAuthenticationStepKeepsTheRulesOfAnOperation() {
		assertThat(errorsOf(InvokerFiles.authenticationExample())).isEmpty();
	}

	/**
	 * The step ID is also the start of each step reference to the step. A later rule of the step references can give
	 * more errors for the changed ID, so the test looks for the error of the ID only.
	 */
	@Test
	void checkGivesInvalidIdAtTheStepWhenTheIdOfAnAuthenticationStepIsNoId() {
		String file = changed(InvokerFiles.authenticationExample(), "    <operation id=\"method-B\">",
				"    <operation id=\"2method-B\">");

		assertThat(errorsOf(file)).contains(new Found(21, STEP_2 + "/@id", "invalid-id"));
	}

	@Test
	void checkGivesUnknownItemAtTheHeaderWhenAPlaceholderInAnAuthenticationStepNamesNoItem() {
		String file = changed(InvokerFiles.authenticationExample(), STEP_2_HEADER,
				"<header name=\"sessionID\">{sessionId}</header>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(23, STEP_2 + "/request/headers/header[1]", "unknown-item"));
	}

	@Test
	void checkGivesQueryInUrlAtTheUrlWhenTheUrlOfAnAuthenticationStepHasAQueryString() {
		String file = changed(InvokerFiles.authenticationExample(), STEP_1_REQUEST,
				STEP_1_REQUEST.replace("{url}/oauth2/token", "{url}/oauth2/token?grant_type=password"));

		assertThat(errorsOf(file)).containsExactly(new Found(13, STEP_1 + "/request/@url", "query-in-url"));
	}

	/** The parameter has a default value, so that the step needs no input. */
	@Test
	void checkGivesPathParameterNotInUrlWhenAPathParameterOfAnAuthenticationStepIsNotInItsUrl() {
		String file = changed(InvokerFiles.authenticationExample(), STEP_1_REQUEST,
				STEP_1_REQUEST + "<params><param name=\"realm\" in=\"path\">main</param></params>");

		assertThat(errorsOf(file))
			.containsExactly(new Found(13, STEP_1 + "/request/params/param[1]", "path-parameter-not-in-url"));
	}

	@Test
	void checkGivesContentTypeHeaderNotAllowedWhenTheRequestOfAnAuthenticationStepHasTheHeaderContentType() {
		String file = changed(InvokerFiles.authenticationExample(), STEP_2_HEADER,
				STEP_2_HEADER + "<header name=\"Content-Type\">application/json</header>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(23, STEP_2 + "/request/headers/header[2]", "content-type-header-not-allowed"));
	}

	@Test
	void checkGivesTheErrorsOfTheHeaderWhenARequestOfAnAuthenticationStepHasAHeaderThatNoRequestCanHave() {
		String file = changed(InvokerFiles.authenticationExample(), STEP_2_HEADER,
				STEP_2_HEADER + "<header name=\"X Team\">\u0416</header>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(23, STEP_2 + "/request/headers/header[2]/@name", "invalid-header-name"),
				new Found(23, STEP_2 + "/request/headers/header[2]", "invalid-header-value"));
	}

	@Test
	void checkGivesInvalidMediaTypeWhenTheBodyOfAnAuthenticationStepHasNoMediaType() {
		String file = changed(InvokerFiles.authenticationExample(), "<body contentType=\"application/json\">",
				"<body contentType=\"json\">");

		assertThat(errorsOf(file))
			.containsExactly(new Found(24, STEP_2 + "/request/body/@contentType", "invalid-media-type"));
	}

	/** The array field is not required, so that the step needs no input for it. */
	@Test
	void checkGivesMissingItemsWhenAnArrayFieldOfAnAuthenticationStepHasNoItems() {
		String file = changed(InvokerFiles.authenticationExample(), STEP_2_FIELD,
				STEP_2_FIELD + "<field name=\"scopes\" type=\"array\"/>");

		assertThat(errorsOf(file)).containsExactly(new Found(24, STEP_2 + "/request/body/field[2]", "missing-items"));
	}

	@Test
	void checkGivesInvalidStatusWhenAResponseOfAnAuthenticationStepHasAnIncorrectStatus() {
		String file = changed(InvokerFiles.authenticationExample(), "<response status=\"200\"><errorIf",
				"<response status=\"600\"><errorIf");

		assertThat(errorsOf(file))
			.containsExactly(new Found(26, STEP_2 + "/responses/response[1]/@status", "invalid-status"));
	}

	@Test
	void checkGivesInvalidErrorConditionWhenAnErrorConditionOfAnAuthenticationStepHasNoPathForExists() {
		String file = changed(InvokerFiles.authenticationExample(), "<errorIf path=\"body.$.error\" exists=\"true\"/>",
				"<errorIf exists=\"true\"/>");

		assertThat(errorsOf(file)).containsExactly(
				new Found(26, STEP_2 + "/responses/response[1]/errorIf[1]", "invalid-error-condition"));
	}

}
