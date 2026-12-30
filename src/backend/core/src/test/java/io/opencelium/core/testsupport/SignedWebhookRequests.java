package io.opencelium.core.testsupport;

import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;

/// An assertion about a signature key compares inside and shows no value.
public final class SignedWebhookRequests {

	public static final String GITHUB_SIGNATURE = """
			{ "header": "X-Hub-Signature-256", "prefix": "sha256=", "encoding": "hex" }""";

	public static final String SHOPIFY_SIGNATURE = """
			{ "header": "X-Shopify-Hmac-Sha256", "encoding": "base64" }""";

	private static final String SIGNATURE_KEY = "signatureKey";

	private static final SecureRandom RANDOM = new SecureRandom();

	private SignedWebhookRequests() {
	}

	/// Without a signature key, so core makes one.
	public static String makeBody(String workflowKey, String signature) {
		return makeBodyWith(workflowKey, "\"callForm\": \"signed\", \"signature\": " + signature);
	}

	/// The signature key must need no JSON escape.
	public static String makeBody(String workflowKey, String signature, String signatureKey) {
		return makeBodyWith(workflowKey, "\"callForm\": \"signed\", \"signature\": " + signature + ", \"" + SIGNATURE_KEY
				+ "\": \"" + signatureKey + "\"");
	}

	/// The fields have their JSON form, for example `"callForm": "signed"`.
	public static String makeBodyWith(String workflowKey, String fields) {
		return "{\"workflow\": \"" + workflowKey + "\", \"name\": \"" + WebhookCalls.NAME + "\", " + fields + "}";
	}

	public static SignedWebhook make(MockMvcTester mvc, String sessionJwt, String workflowKey) {
		MvcTestResult make = WebhookRequests.make(mvc, sessionJwt, makeBody(workflowKey, GITHUB_SIGNATURE));
		return new SignedWebhook(WebhookRequests.keyOf(make), signatureKeyOf(make));
	}

	public static String signatureKeyOf(MvcTestResult make) {
		return WebhookRequests.textOf(make, SIGNATURE_KEY);
	}

	public static Map<String, @Nullable Object> withoutTheSignatureKey(MvcTestResult make) {
		Map<String, @Nullable Object> fields = new HashMap<>(WorkflowRequests.fieldsOf(make));
		fields.remove(SIGNATURE_KEY);
		return fields;
	}

	public static void assertShowsNoSignatureKey(MvcTestResult response, String signatureKey) {
		boolean shown = LoginRequests.bodyOf(response).contains(signatureKey);
		assertThat(shown).as("the signature key in the response").isFalse();
	}

	public static String aSignatureKey(int characters) {
		byte[] bytes = new byte[characters];
		RANDOM.nextBytes(bytes);
		return HexFormat.of().formatHex(bytes).substring(0, characters);
	}

	public record SignedWebhook(String key, String signatureKey) {

		/// Without the signature key: a failed assertion shows the text of a record.
		@Override
		public String toString() {
			return "SignedWebhook[key=" + key + ", signatureKey=****]";
		}

	}

}
