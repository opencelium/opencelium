package io.opencelium.core.trigger.webhook;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldProblem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

class WebhookFieldsTest {

	@ParameterizedTest(name = "enabled: {0}, callForm: {1}")
	@MethodSource("correctValues")
	void examineGivesEachFieldWhenTheBodyIsCorrect(boolean enabled, String callForm, CallForm expected) {
		Map<String, @Nullable Object> body = with("enabled", enabled);
		body.put("callForm", callForm);

		WebhookFields fields = WebhookFields.examine(body);

		assertGives(fields, enabled, expected);
	}

	static Stream<Arguments> correctValues() {
		return Stream.of(arguments(true, "link-only", CallForm.LINK_ONLY),
				arguments(false, "link-and-key", CallForm.LINK_AND_KEY));
	}

	@Test
	void examineGivesTheDefaultsWhenTheBodyDoesNotHaveTheOptionalFields() {
		Map<String, @Nullable Object> withNull = with("enabled", null);
		withNull.put("callForm", null);
		withNull.put("parameters", null);

		assertGives(WebhookFields.examine(necessaryFields()), true, CallForm.LINK_AND_KEY);
		assertGives(WebhookFields.examine(withNull), true, CallForm.LINK_AND_KEY);
	}

	@Test
	void examineGivesTheNameWhenItHas100Characters() {
		String name = "n".repeat(100);

		WebhookFields fields = WebhookFields.examine(with("name", name));

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.name()).as("name").isEqualTo(name);
	}

	@ParameterizedTest
	@MethodSource("incorrectNames")
	void examineNamesTheNameWhenItBreaksARuleOfAScheduleName(String name) {
		WebhookFields fields = WebhookFields.examine(with("name", name));

		assertThat(fields.errors()).containsExactly(new FieldError("name", FieldProblem.WRONG_FORM));
	}

	static Stream<String> incorrectNames() {
		return Stream.of("", "n".repeat(101), "Ticket\nsystem");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "signed", "LINK_ONLY", "Link-Only", "link-only " })
	void examineNamesTheCallFormWhenCoreDoesNotKnowIt(String callForm) {
		WebhookFields fields = WebhookFields.examine(with("callForm", callForm));

		assertThat(fields.errors()).containsExactly(new FieldError("callForm", FieldProblem.WRONG_FORM));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "workflow", "name" })
	void examineNamesANecessaryFieldWhenTheBodyDoesNotHaveIt(String field) {
		Map<String, @Nullable Object> without = necessaryFields();
		without.remove(field);

		assertThat(WebhookFields.examine(without).errors()).as("without the field")
			.containsExactly(new FieldError(field, FieldProblem.MISSING_FIELD));
		assertThat(WebhookFields.examine(with(field, null)).errors()).as("with a JSON null")
			.containsExactly(new FieldError(field, FieldProblem.MISSING_FIELD));
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("valuesOfAWrongType")
	void examineNamesTheFieldWhenItsValueHasAWrongType(String field, Object value) {
		WebhookFields fields = WebhookFields.examine(with(field, value));

		assertThat(fields.errors()).containsExactly(new FieldError(field, FieldProblem.WRONG_TYPE));
	}

	static Stream<Arguments> valuesOfAWrongType() {
		return Stream.of(arguments("workflow", 5), arguments("name", true), arguments("enabled", "true"),
				arguments("callForm", 5), arguments("callForm", List.of("link-only")));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "colour", "parameter", "key", "accessKey", "callPath", "callform" })
	void examineNamesTheFieldWhenAMakeHasNoSuchField(String field) {
		WebhookFields fields = WebhookFields.examine(with(field, List.of()));

		assertThat(fields.errors()).containsExactly(new FieldError(field, FieldProblem.UNKNOWN_FIELD));
	}

	@Test
	void examineNamesNoFieldWhenTheParametersAreCorrect() {
		WebhookFields fields = WebhookFields.examine(
				with("parameters", List.of(Map.of("in", "body", "path", "$.ticket.id", "type", "number"))));

		assertThat(fields.errors()).isEmpty();
	}

	@Test
	void examineNamesTheFieldOfTheParameterWhenItIsIncorrect() {
		WebhookFields fields = WebhookFields.examine(
				with("parameters", List.of(Map.of("in", "header", "path", "$.ticket.id", "type", "number"))));

		assertThat(fields.errors()).containsExactly(new FieldError("parameters[0].in", FieldProblem.WRONG_FORM));
	}

	@Test
	void examineNamesEachIncorrectFieldWhenTheBodyHasMoreThan1() {
		Map<String, @Nullable Object> body = new HashMap<>();
		body.put("name", "");
		body.put("enabled", "no");
		body.put("callForm", "signed");
		body.put("colour", "red");

		WebhookFields fields = WebhookFields.examine(body);

		assertThat(fields.errors()).extracting(FieldError::field)
			.containsExactlyInAnyOrder("workflow", "name", "enabled", "callForm", "colour");
	}

	private static void assertGives(WebhookFields fields, boolean enabled, CallForm callForm) {
		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields).extracting(WebhookFields::workflow, WebhookFields::name, WebhookFields::enabled,
				WebhookFields::callForm)
			.containsExactly("4d1e90", "Ticket system", enabled, callForm);
	}

	private static Map<String, @Nullable Object> with(String field, @Nullable Object value) {
		Map<String, @Nullable Object> body = necessaryFields();
		body.put(field, value);
		return body;
	}

	private static Map<String, @Nullable Object> necessaryFields() {
		return new HashMap<>(Map.of("workflow", "4d1e90", "name", "Ticket system"));
	}

}
