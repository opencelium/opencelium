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

class SignatureFieldsTest {

	private static final String HEADER = "header";

	private static final String PREFIX = "prefix";

	private static final String ENCODING = "encoding";

	@ParameterizedTest(name = "{0}")
	@MethodSource("signaturesOfTheSystems")
	void examineGivesTheSignatureWhenItsFieldsAreCorrect(String system, Map<String, Object> body,
			SignatureForm expected) {
		SignatureFields fields = SignatureFields.examine(body);

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.signature()).as("signature").isEqualTo(expected);
	}

	static Stream<Arguments> signaturesOfTheSystems() {
		return Stream.of(
				arguments("GitHub and Zammad",
						Map.of(HEADER, "X-Hub-Signature-256", PREFIX, "sha256=", ENCODING, "hex"),
						new SignatureForm("X-Hub-Signature-256", "sha256=", SignatureEncoding.HEX)),
				arguments("Jira", Map.of(HEADER, "X-Hub-Signature", PREFIX, "sha256=", ENCODING, "hex"),
						new SignatureForm("X-Hub-Signature", "sha256=", SignatureEncoding.HEX)),
				arguments("Shopify", Map.of(HEADER, "X-Shopify-Hmac-Sha256", ENCODING, "base64"),
						new SignatureForm("X-Shopify-Hmac-Sha256", null, SignatureEncoding.BASE64)));
	}

	@Test
	void examineGivesNoSignatureAndNoErrorWhenTheBodyDoesNotHaveIt() {
		SignatureFields fields = SignatureFields.examine(null);

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.signature()).as("signature").isNull();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "x", "Az09!#$%&'*+-.^_`|~", "X-Webhook-Access-Key-2", "X-Webhook-Access" })
	void examineGivesTheHeaderWhenItHasOnlyTheCharactersOfAHeaderName(String header) {
		SignatureFields fields = SignatureFields.examine(with(HEADER, header));

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.signature()).as("signature")
			.isEqualTo(new SignatureForm(header, "sha256=", SignatureEncoding.HEX));
	}

	@ParameterizedTest
	@MethodSource("incorrectHeaders")
	void examineNamesTheHeaderWhenItIsNoHeaderName(String header) {
		SignatureFields fields = SignatureFields.examine(with(HEADER, header));

		assertThat(fields.errors()).containsExactly(new FieldError("signature.header", FieldProblem.WRONG_FORM));
	}

	static Stream<String> incorrectHeaders() {
		return Stream.of("", " ", "X-Signature ", "X Signature", "X-Signature:", "X/Signature", "X-Signätur",
				"X-Signature\r\nX-Other", "X-Signature\t");
	}

	/// The name of a header is not case-sensitive.
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "X-Webhook-Access-Key", "x-webhook-access-key", "X-WEBHOOK-ACCESS-KEY" })
	void examineNamesTheHeaderWhenItIsTheHeaderOfTheAccessKey(String header) {
		SignatureFields fields = SignatureFields.examine(with(HEADER, header));

		assertThat(fields.errors()).containsExactly(new FieldError("signature.header", FieldProblem.WRONG_FORM));
	}

	/// The second character has a `length()` of 2.
	@ParameterizedTest(name = "50 times {0}")
	@ValueSource(strings = { "p", "\uD83D\uDE00" })
	void examineGivesThePrefixWhenItHas50Characters(String character) {
		String prefix = character.repeat(50);

		SignatureFields fields = SignatureFields.examine(with(PREFIX, prefix));

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.signature()).as("signature")
			.isEqualTo(new SignatureForm("X-Hub-Signature-256", prefix, SignatureEncoding.HEX));
	}

	@Test
	void examineNamesThePrefixWhenItHas51Characters() {
		SignatureFields fields = SignatureFields.examine(with(PREFIX, "p".repeat(51)));

		assertThat(fields.errors()).containsExactly(new FieldError("signature.prefix", FieldProblem.WRONG_FORM));
	}

	/// UTF-8 has no form for it, so core would keep a different text.
	@ParameterizedTest(name = "the character {0}")
	@ValueSource(ints = { 0xD800, 0xDC00 })
	void examineNamesThePrefixWhenItHasHalfOfASurrogatePair(int half) {
		SignatureFields fields = SignatureFields.examine(with(PREFIX, "sha256" + Character.toString(half) + "="));

		assertThat(fields.errors()).containsExactly(new FieldError("signature.prefix", FieldProblem.WRONG_FORM));
	}

	@Test
	void examineGivesNoPrefixWhenThePrefixIsNull() {
		SignatureFields fields = SignatureFields.examine(with(PREFIX, null));

		assertThat(fields.errors()).as("errors").isEmpty();
		assertThat(fields.signature()).as("signature")
			.isEqualTo(new SignatureForm("X-Hub-Signature-256", null, SignatureEncoding.HEX));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "", "base32", "base64url", "hex ", "sha256" })
	void examineNamesTheEncodingWhenCoreDoesNotKnowIt(String encoding) {
		SignatureFields fields = SignatureFields.examine(with(ENCODING, encoding));

		assertThat(fields.errors()).containsExactly(new FieldError("signature.encoding", FieldProblem.WRONG_FORM));
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { HEADER, ENCODING })
	void examineNamesANecessaryFieldWhenTheSignatureDoesNotHaveIt(String field) {
		Map<String, @Nullable Object> without = signature();
		without.remove(field);
		FieldError missing = new FieldError("signature." + field, FieldProblem.MISSING_FIELD);

		assertThat(SignatureFields.examine(without).errors()).as("without the field").containsExactly(missing);
		assertThat(SignatureFields.examine(with(field, null)).errors()).as("with a JSON null").containsExactly(missing);
	}

	@ParameterizedTest(name = "{0}: {1}")
	@MethodSource("valuesOfAWrongType")
	void examineNamesTheFieldWhenItsValueIsNoText(String field, Object value) {
		SignatureFields fields = SignatureFields.examine(with(field, value));

		assertThat(fields.errors()).containsExactly(new FieldError("signature." + field, FieldProblem.WRONG_TYPE));
	}

	static Stream<Arguments> valuesOfAWrongType() {
		return Stream.of(HEADER, PREFIX, ENCODING)
			.flatMap(field -> Stream.of(5, true, List.of("hex")).map(value -> arguments(field, value)));
	}

	@Test
	void examineNamesTheFieldWhenASignatureHasNoSuchField() {
		SignatureFields fields = SignatureFields.examine(with("algorithm", "sha256"));

		assertThat(fields.errors()).containsExactly(new FieldError("signature.algorithm", FieldProblem.UNKNOWN_FIELD));
	}

	@Test
	void examineNamesEachIncorrectFieldWhenTheSignatureHasMoreThan1() {
		SignatureFields fields = SignatureFields
			.examine(Map.of(HEADER, "X Signature", PREFIX, 5, "algorithm", "sha256"));

		assertThat(fields.errors()).containsExactlyInAnyOrder(
				new FieldError("signature.header", FieldProblem.WRONG_FORM),
				new FieldError("signature.prefix", FieldProblem.WRONG_TYPE),
				new FieldError("signature.encoding", FieldProblem.MISSING_FIELD),
				new FieldError("signature.algorithm", FieldProblem.UNKNOWN_FIELD));
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("valuesThatAreNoJsonObject")
	void examineNamesTheSignatureWhenItIsNoJsonObject(Object signature) {
		SignatureFields fields = SignatureFields.examine(signature);

		assertThat(fields.errors()).containsExactly(new FieldError("signature", FieldProblem.WRONG_TYPE));
	}

	static Stream<Object> valuesThatAreNoJsonObject() {
		return Stream.of("X-Hub-Signature-256", 5, true, List.of(signature()));
	}

	private static Map<String, @Nullable Object> with(String field, @Nullable Object value) {
		Map<String, @Nullable Object> signature = signature();
		signature.put(field, value);
		return signature;
	}

	private static Map<String, @Nullable Object> signature() {
		return new HashMap<>(Map.of(HEADER, "X-Hub-Signature-256", PREFIX, "sha256=", ENCODING, "hex"));
	}

}
