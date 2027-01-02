package io.opencelium.core.workflow.legacy;

import java.util.regex.Pattern;

import tools.jackson.databind.node.ObjectNode;

import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.condition;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.method;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withSteps;
import static io.opencelium.core.testsupport.fixture.OldTemplateFiles.withXmlResponse;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/// The conversion of 1 old condition. In the texts of a test, `<state>` stands for the field `state` of the response of
/// `tickets_read_1`, in an old condition and in an expression.
final class ConvertedCondition {

	private static final String CONDITION = "/draft/nodes/if_1/condition";

	private static final Pattern FIELD = Pattern.compile("<([a-z]+(?:\\[[*0-9]?])?(?:\\.[a-z]+)*)>");

	private ConvertedCondition() {
	}

	static String oldText(String text) {
		return FIELD.matcher(text).replaceAll("{%#FFCFB5.(response).body.\\$.$1%}");
	}

	static String newText(String text) {
		return FIELD.matcher(text).replaceAll("{#tickets_read_1.rs.body.\\$.$1}");
	}

	static ConvertedTemplate of(String old) {
		return ConvertedTemplate.of(fileWith(old));
	}

	/// The IF `if_2` has a correct condition.
	static ObjectNode fileWith(String old) {
		return withSteps(method("0", "tickets.read").put("color", "#FFCFB5"), condition("1", oldText(old)),
				condition("2"));
	}

	/// The expression of `if_1`.
	static String expressionOf(String old) {
		ConvertedTemplate converted = of(old);
		assertThat(converted.stopScripts()).as("the stop scripts for %s", old).isEmpty();
		assertThat(converted.warnings()).as("the warnings for %s", old).isEmpty();
		assertThat(converted.node("if_1").get("condition")).as("the condition for %s", old).isInstanceOf(String.class);
		return (String) converted.node("if_1").get("condition");
	}

	static void assertIsAStopScriptWithTheOldText(String old) {
		ConvertedTemplate converted = of(old);
		assertIsTheOnlyStopScript(converted);
		assertThat(converted.stopScripts().get(CONDITION)).as("the code for %s", old).contains("// " + oldText(old));
	}

	static String causeOf(String old) {
		ConvertedTemplate converted = ConvertedTemplate.of(withSteps(method("0", "tickets.read").put("color", "#FFCFB5"),
				withXmlResponse(method("1", "users.read").put("color", "#E6A8D7")), condition("2", oldText(old))));
		assertThat(converted.causes()).as("the causes for %s", old).containsOnlyKeys(CONDITION);
		return converted.causes().get(CONDITION);
	}

	/// The expression of `if_2` shows that the converter reads conditions.
	static void assertIsTheOnlyStopScript(ConvertedTemplate converted) {
		assertThat(converted.node("if_2")).as("the IF with the correct condition")
			.containsEntry("condition", newText("<state> == 'open'"));
		assertThat(converted.stopScripts()).containsOnlyKeys(CONDITION);
		assertThat(converted.warningTuples()).containsExactly(tuple("if_1", CONDITION, "stop-script"));
	}

}
