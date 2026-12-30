package io.opencelium.core.testsupport;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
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

	private static final String SIGNATURE_KEY_PATH = WebhookRequests.PATH + "/{key}/signature-key";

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

	/// The signature key must need no JSON escape, and no response shows it.
	public static SignedWebhook make(MockMvcTester mvc, String sessionJwt, String workflowKey, String signature,
			String signatureKey) {
		MvcTestResult make = WebhookRequests.make(mvc, sessionJwt, makeBody(workflowKey, signature, signatureKey));
		return new SignedWebhook(WebhookRequests.keyOf(make), signatureKey);
	}

	/// Without a body, so core makes the signature key.
	public static MvcTestResult replaceTheSignatureKey(MockMvcTester mvc, String sessionJwt, String key) {
		return mvc.post().uri(SIGNATURE_KEY_PATH, key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/// The signature key must need no JSON escape.
	public static MvcTestResult replaceTheSignatureKey(MockMvcTester mvc, String sessionJwt, String key,
			String signatureKey) {
		return replaceTheSignatureKey(mvc, sessionJwt, key, MediaType.APPLICATION_JSON,
				"{\"" + SIGNATURE_KEY + "\": \"" + signatureKey + "\"}");
	}

	public static MvcTestResult replaceTheSignatureKey(MockMvcTester mvc, String sessionJwt, String key,
			MediaType mediaType, String body) {
		return mvc.post().uri(SIGNATURE_KEY_PATH, key).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.contentType(mediaType).content(body).exchange();
	}

	/// Only for a signature key that core made: no signature from outside the code can exist for it.
	public static String calculatedSignatureOf(String signatureKey, byte[] body) throws GeneralSecurityException {
		Mac mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(signatureKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		return HexFormat.of().formatHex(mac.doFinal(body));
	}

	public static String signatureKeyOf(MvcTestResult make) {
		return WebhookRequests.textOf(make, SIGNATURE_KEY);
	}

	public static String newSignatureKeyOf(MvcTestResult replacementOrChange) {
		return WebhookRequests.newTextOf(replacementOrChange, SIGNATURE_KEY);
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

	/// A failure of the assertion shows only the names of the fields.
	public static void assertHasNoFieldForAKey(MvcTestResult replacementOrChange) {
		assertThat(replacementOrChange).as("the request that gives no new key").hasStatusOk()
			.hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		assertThat(WorkflowRequests.fieldsOf(replacementOrChange).keySet()).as("the fields of the response")
			.contains("key", "callForm")
			.doesNotContain("accessKey", SIGNATURE_KEY);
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
