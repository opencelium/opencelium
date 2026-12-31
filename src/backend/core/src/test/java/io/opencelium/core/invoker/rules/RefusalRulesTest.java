package io.opencelium.core.invoker.rules;

import java.util.Collections;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.invoker.check.InvokerCheckRun.Found;
import io.opencelium.core.testsupport.fixture.InvokerFiles;

import static io.opencelium.core.invoker.check.InvokerCheckRun.errorsOf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// The refusal rules of the example file start on line 7, so its first rule is on line 8.
class RefusalRulesTest {

	private static final String RULES = "/invoker/tooManyRequests";

	private static final String BUSY = "<response status=\"503\"/>";

	@Test
	void checkGivesInvalidRefusalRuleWhenTheStatusCode200HasNoText() {
		assertInvalidRule("<response status=\"200\"/>");
	}

	@Test
	void checkGivesNoErrorWhenTheStatusCode503HasNoText() {
		assertValid(BUSY);
	}

	@ParameterizedTest
	@ValueSource(strings = { "201", "204", "299" })
	void checkGivesInvalidRefusalRuleWhenAnotherStatusCodeOfASuccessHasNoText(String status) {
		assertInvalidRule("<response status=\"" + status + "\"/>");
	}

	@ParameterizedTest
	@ValueSource(strings = { "200", "204", "299", "400", "403", "429", "499", "500", "503", "599" })
	void checkGivesNoErrorWhenAPermittedStatusCodeHasAText(String status) {
		assertValid("<response status=\"" + status + "\" contains=\"THROTTLED\"/>");
	}

	@ParameterizedTest
	@ValueSource(strings = { "400", "403", "429", "499", "500", "599" })
	void checkGivesNoErrorWhenAnErrorHasNoText(String status) {
		assertValid("<response status=\"" + status + "\"/>");
	}

	/// The last text has the digits of another alphabet.
	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "100", "199", "300", "302", "399", "600", "999", "0", "40", "4000", "0503", "+503", "-503",
			" 503", "503 ", "503.0", "5e2", "2XX", "5XX", "default", "", "\uFF15\uFF10\uFF13" })
	void checkGivesInvalidRefusalRuleWhenTheStatusCodeIsNotPermitted(String status) {
		assertInvalidRule("<response status=\"" + status + "\" contains=\"THROTTLED\"/>");
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 200 })
	void checkGivesNoErrorWhenTheTextHas1To200Characters(int length) {
		assertValid("<response status=\"200\" contains=\"" + "x".repeat(length) + "\"/>");
	}

	@ParameterizedTest(name = "the status code {0}")
	@ValueSource(strings = { "200", "503" })
	void checkGivesInvalidRefusalRuleWhenTheTextIsEmptyOrHas201Characters(String status) {
		assertInvalidRule("<response status=\"" + status + "\" contains=\"\"/>");
		assertInvalidRule("<response status=\"" + status + "\" contains=\"" + "x".repeat(201) + "\"/>");
	}

	/// Java counts 2 `char` values for such a character.
	@Test
	void checkGivesInvalidRefusalRuleOnlyWhenTheTextHasMoreThan200CharactersOutsideTheBasicPlane() {
		String character = Character.toString(0x1D11E);

		assertValid("<response status=\"200\" contains=\"" + character.repeat(200) + "\"/>");
		assertInvalidRule("<response status=\"200\" contains=\"" + character.repeat(201) + "\"/>");
	}

	@Test
	void checkGivesNoErrorWhen2RulesHaveTheSameStatusCode() {
		assertValid("<response status=\"403\" contains=\"rateLimitExceeded\"/>",
				"<response status=\"403\" contains=\"quota\"/>");
	}

	@Test
	void checkGivesAnErrorForEachIncorrectRuleInTheOrderOfTheFile() {
		String file = withRules("<response status=\"200\"/>", BUSY, "<response status=\"302\" contains=\"x\"/>");

		assertThat(errorsOf(file)).extracting(Found::line, Found::code)
			.containsExactly(tuple(8, "invalid-refusal-rule"), tuple(10, "invalid-refusal-rule"));
	}

	@Test
	void checkGivesNoErrorWhenTheFileHas10Rules() {
		assertValid(Collections.nCopies(10, BUSY).toArray(String[]::new));
	}

	@Test
	void checkGivesRepeatedElementAtTheLastRuleWhenTheFileHas11Rules() {
		assertThat(errorsOf(withRules(Collections.nCopies(11, BUSY).toArray(String[]::new))))
			.containsExactly(new Found(18, RULES + "/response[11]", "repeated-element"));
	}

	@Test
	void checkGivesMissingElementWhenTheElementHasNoRule() {
		assertThat(errorsOf(withRules()))
			.containsExactly(new Found(7, RULES + "/response", "missing-element"));
	}

	@Test
	void checkGivesMissingAttributeWhenARuleHasNoStatusCode() {
		assertThat(errorsOf(withRules("<response contains=\"THROTTLED\"/>")))
			.containsExactly(new Found(8, RULES + "/response[1]/@status", "missing-attribute"));
	}

	private static void assertValid(String... rules) {
		assertThat(errorsOf(withRules(rules))).isEmpty();
	}

	/// The error can name the rule or 1 of its attributes.
	private static void assertInvalidRule(String rule) {
		assertThat(errorsOf(withRules(rule))).as("the errors of %s", rule).singleElement().satisfies(error -> {
			assertThat(error.code()).isEqualTo("invalid-refusal-rule");
			assertThat(error.line()).isEqualTo(8);
			assertThat(error.path()).startsWith(RULES + "/response[1]");
		});
	}

	private static String withRules(String... rules) {
		return InvokerFiles.withRefusalRules(InvokerFiles.example(), rules);
	}

}
