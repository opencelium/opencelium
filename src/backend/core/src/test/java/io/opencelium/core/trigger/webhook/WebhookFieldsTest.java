package io.opencelium.core.trigger.webhook;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.core.testsupport.SignedWebhookRequests;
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
	@ValueSource(strings = { "", "open", "LINK_ONLY", "Link-Only", "link-only " })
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
		body.put("callForm", "open");
		body.put("colour", "red");

		WebhookFields fields = WebhookFields.examine(body);

		assertThat(fields.errors()).extracting(FieldError::field)
			.containsExactlyInAnyOrder("workflow", "name", "enabled", "callForm", "colour");
	}

	@Test
	void examineGivesTheCallFormSignedWhenTheBodyHasASignature() {
		WebhookFields fields = WebhookFields.examine(signed());

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.callForm()).as("callForm").isNotNull();
		assertThat(fields.callForm().text()).as("callForm").isEqualTo("signed");
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "link-and-key", "link-only" })
	void examineNamesNoFieldWhenAnotherCallFormHasASignature(String callForm) {
		Map<String, @Nullable Object> body = signed();
		body.put("callForm", callForm);

		assertThat(WebhookFields.examine(body).errors()).isEmpty();
	}

	@Test
	void examineNamesTheSignatureWhenTheCallFormIsSignedAndTheBodyDoesNotHaveIt() {
		Map<String, @Nullable Object> without = with("callForm", "signed");
		Map<String, @Nullable Object> withNull = with("callForm", "signed");
		withNull.put("signature", null);
		FieldError missing = new FieldError("signature", FieldProblem.MISSING_FIELD);

		assertThat(WebhookFields.examine(without).errors()).as("without the field").containsExactly(missing);
		assertThat(WebhookFields.examine(withNull).errors()).as("with a JSON null").containsExactly(missing);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "signed", "link-and-key", "link-only" })
	void examineNamesTheFieldOfTheSignatureWhenItIsIncorrect(String callForm) {
		Map<String, @Nullable Object> body = with("callForm", callForm);
		body.put("signature", Map.of("header", "X-Webhook-Access-Key", "encoding", "hex"));

		assertThat(WebhookFields.examine(body).errors())
			.containsExactly(new FieldError("signature.header", FieldProblem.WRONG_FORM));
	}

	@ParameterizedTest(name = "{0} characters")
	@ValueSource(ints = { 16, 17, 255, 256 })
	void examineNamesNoFieldWhenTheSignatureKeyHas16To256Characters(int characters) {
		Map<String, @Nullable Object> body = signed();
		body.put("signatureKey", SignedWebhookRequests.aSignatureKey(characters));

		assertThat(WebhookFields.examine(body).errors()).isEmpty();
	}

	@Test
	void examineNamesNoFieldWhenTheSignatureKeyIsNull() {
		Map<String, @Nullable Object> body = signed();
		body.put("signatureKey", null);

		assertThat(WebhookFields.examine(body).errors()).isEmpty();
	}

	@ParameterizedTest(name = "{0} characters")
	@ValueSource(ints = { 0, 1, 15, 257 })
	void examineNamesTheSignatureKeyWhenItsLengthIsOutsideTheLimits(int characters) {
		Map<String, @Nullable Object> body = signed();
		body.put("signatureKey", SignedWebhookRequests.aSignatureKey(characters));

		assertThat(WebhookFields.examine(body).errors())
			.containsExactly(new FieldError("signatureKey", FieldProblem.WRONG_FORM));
	}

	@ParameterizedTest(name = "the character {0}")
	@ValueSource(ints = { 0x00, 0x09, 0x0A, 0x7F, 0x85 })
	void examineNamesTheSignatureKeyWhenItHasAControlCharacter(int controlCharacter) {
		Map<String, @Nullable Object> body = signed();
		body.put("signatureKey", SignedWebhookRequests.aSignatureKey(20) + Character.toString(controlCharacter)
				+ SignedWebhookRequests.aSignatureKey(20));

		assertThat(WebhookFields.examine(body).errors())
			.containsExactly(new FieldError("signatureKey", FieldProblem.WRONG_FORM));
	}

	/// UTF-8 has no form for it, so core would keep a different text.
	@ParameterizedTest(name = "the character {0}")
	@ValueSource(ints = { 0xD800, 0xDC00 })
	void examineNamesTheSignatureKeyWhenItHasHalfOfASurrogatePair(int half) {
		Map<String, @Nullable Object> body = signed();
		body.put("signatureKey", SignedWebhookRequests.aSignatureKey(20) + Character.toString(half)
				+ SignedWebhookRequests.aSignatureKey(20));

		assertThat(WebhookFields.examine(body).errors())
			.containsExactly(new FieldError("signatureKey", FieldProblem.WRONG_FORM));
	}

	@Test
	void examineNamesNoFieldWhenTheSignatureKeyHas256CharactersOfASurrogatePairEach() {
		Map<String, @Nullable Object> body = signed();
		body.put("signatureKey", aSignatureKeyOfSurrogatePairs(256));

		assertThat(WebhookFields.examine(body).errors()).isEmpty();
	}

	@Test
	void examineNamesTheSignatureKeyWhenItHas15CharactersOfASurrogatePairEach() {
		Map<String, @Nullable Object> body = signed();
		body.put("signatureKey", aSignatureKeyOfSurrogatePairs(15));

		assertThat(WebhookFields.examine(body).errors())
			.containsExactly(new FieldError("signatureKey", FieldProblem.WRONG_FORM));
	}

	@Test
	void examineNamesTheSignatureKeyWhenItIsNoText() {
		Map<String, @Nullable Object> body = signed();
		body.put("signatureKey", List.of(SignedWebhookRequests.aSignatureKey(20)));

		assertThat(WebhookFields.examine(body).errors())
			.containsExactly(new FieldError("signatureKey", FieldProblem.WRONG_TYPE));
	}

	/// Without `callForm`, the call form is `link-and-key`.
	@ParameterizedTest
	@NullSource
	@ValueSource(strings = { "link-and-key", "link-only" })
	void examineNamesOnlyTheSignatureKeyWhenTheCallFormIsNotSigned(@Nullable String callForm) {
		Map<String, @Nullable Object> body = signed();
		body.put("callForm", callForm);
		body.put("signatureKey", SignedWebhookRequests.aSignatureKey(40));

		assertThat(WebhookFields.examine(body).errors()).extracting(FieldError::field).containsExactly("signatureKey");
	}

	/// The comparison shows no value.
	@Test
	void toStringDoesNotShowTheSignatureKeyWhenTheBodyHasOne() {
		String signatureKey = SignedWebhookRequests.aSignatureKey(40);
		Map<String, @Nullable Object> body = signed();
		body.put("signatureKey", signatureKey);

		WebhookFields fields = WebhookFields.examine(body);

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.toString().contains(signatureKey)).as("the signature key in the text").isFalse();
	}

	private static void assertGives(WebhookFields fields, boolean enabled, CallForm callForm) {
		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields).extracting(WebhookFields::workflow, WebhookFields::name, WebhookFields::enabled,
				WebhookFields::callForm)
			.containsExactly("4d1e90", "Ticket system", enabled, callForm);
	}

	/// The `length()` of the text is 2 times the number of its characters.
	private static String aSignatureKeyOfSurrogatePairs(int characters) {
		return new SecureRandom().ints(characters, 0x1F600, 0x1F650)
			.mapToObj(Character::toString)
			.collect(Collectors.joining());
	}

	private static Map<String, @Nullable Object> signed() {
		Map<String, @Nullable Object> body = with("callForm", "signed");
		body.put("signature", Map.of("header", "X-Hub-Signature-256", "prefix", "sha256=", "encoding", "hex"));
		return body;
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
