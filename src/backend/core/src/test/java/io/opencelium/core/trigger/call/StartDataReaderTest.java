package io.opencelium.core.trigger.call;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.testsupport.fixture.SignedBody;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

class StartDataReaderTest {

	private static final String SIGNATURE_HEADER = "X-Hub-Signature-256";

	private static final String SIGNATURE = "sha256=" + SignedBody.HELLO.signature();

	private static final String ACCESS_KEY = "text-of-an-access-key";

	private static final String EVENT_HEADER = "X-GitHub-Event";

	private final SettingReader settings = mock(SettingReader.class);

	private final StartDataReader reader = new StartDataReader(settings);

	private boolean withItsLength = true;

	private final MockHttpServletRequest call = new MockHttpServletRequest("POST", "/api/webhooks/7c20e1/call") {

		@Override
		public long getContentLengthLong() {
			return withItsLength ? super.getContentLengthLong() : -1;
		}

	};

	@BeforeEach
	void limitTheBodyTo1Megabyte() {
		given(settings.integer("webhooks.max-body-size-mb")).willReturn(1);
	}

	/// The signature applies to these bytes, so no change into a text can come before.
	@ParameterizedTest(name = "{0}")
	@EnumSource(names = { "HELLO", "EMPTY", "JSON_IN_ISO_8859_1", "NOT_UTF_8", "FORM", "ONE_MEGABYTE" })
	void readBodyGivesTheBytesAsTheCallerSentThemWhenTheyAreInTheLimit(SignedBody body) {
		call.setContentType(body.mediaType());
		call.setContent(body.bytes());

		assertThat(reader.readBody(call)).get().isEqualTo(body.bytes());
	}

	@ParameterizedTest(name = "with its length: {0}")
	@ValueSource(booleans = { true, false })
	void readBodyGivesNothingWhenTheBodyIs1ByteAboveItsLimit(boolean withItsLength) {
		this.withItsLength = withItsLength;
		call.setContent(SignedBody.ONE_BYTE_ABOVE_ONE_MEGABYTE.bytes());

		assertThat(reader.readBody(call)).isEmpty();
	}

	/// An empty text is in each value, so a signed call must not count as a call with an empty access key.
	@Test
	void startDataOfKeepsEachOtherHeaderWhenTheCallIsSigned() {
		call.addHeader(SIGNATURE_HEADER, SIGNATURE);
		call.addHeader(EVENT_HEADER, "issues");
		call.addHeader("Accept", "text/plain");
		call.addHeader("Accept", "application/json");
		call.addHeader("X-Empty", "");

		assertThat(startDataOf(null, SIGNATURE_HEADER).headers()).isEqualTo(Map.of(EVENT_HEADER, List.of("issues"),
				"Accept", List.of("text/plain", "application/json"), "X-Empty", List.of("")));
	}

	@ParameterizedTest(name = "{0}, the access key: {1}")
	@CsvSource({ "X-Hub-Signature-256,", "x-hub-signature-256,", "X-HUB-SIGNATURE-256,",
			"X-Hub-Signature-256, " + ACCESS_KEY, "x-hub-signature-256, " + ACCESS_KEY })
	void startDataOfLeavesOutTheHeaderWithTheSignatureWhenItsNameHasOtherLetters(String name,
			@Nullable String accessKey) {
		call.addHeader(name, SIGNATURE);
		call.addHeader(EVENT_HEADER, "issues");

		assertThat(startDataOf(accessKey, SIGNATURE_HEADER).headers()).containsOnlyKeys(EVENT_HEADER);
	}

	@Test
	void startDataOfLeavesOutEachHeaderWithACredentialWhenTheCallIsSigned() {
		call.addHeader("authorization", "Bearer token-of-the-other-system");
		call.addHeader("Proxy-Authorization", "Basic token-of-the-proxy");
		call.addHeader("X-Webhook-Access-Key", ACCESS_KEY);
		call.addHeader(EVENT_HEADER, "issues");

		assertThat(startDataOf(null, SIGNATURE_HEADER).headers()).containsOnlyKeys(EVENT_HEADER);
	}

	@Test
	void startDataOfLeavesOutTheHeaderWithTheLinkWhenTheCallHasAnAccessKey() {
		call.addHeader("X-Original-URL", "https://example.com/api/webhooks/7c20e1/call/" + ACCESS_KEY + "?a=1");
		call.addHeader(SIGNATURE_HEADER, SIGNATURE);
		call.addHeader(EVENT_HEADER, "issues");

		assertThat(startDataOf(ACCESS_KEY, SIGNATURE_HEADER).headers()).containsOnlyKeys(EVENT_HEADER);
	}

	@Test
	void startDataOfKeepsTheHeaderWithASignatureWhenTheWebhookHasNoSignature() {
		call.addHeader(SIGNATURE_HEADER, SIGNATURE);

		assertThat(startDataOf(ACCESS_KEY, null).headers()).isEqualTo(Map.of(SIGNATURE_HEADER, List.of(SIGNATURE)));
	}

	@Test
	void startDataOfGivesTheQueryAndTheTextOfTheBodyWhenItsMediaTypeHasACharset() {
		call.setQueryString("host=srv1&tag=a&tag=b%20c");
		call.setContentType(SignedBody.JSON_IN_ISO_8859_1.mediaType());

		RunStartData startData = reader.startDataOf(call, SignedBody.JSON_IN_ISO_8859_1.bytes(), null, SIGNATURE_HEADER);

		assertThat(startData.body()).isEqualTo("{ \"title\": \"Größe\" }");
		assertThat(startData.query()).isEqualTo(Map.of("host", List.of("srv1"), "tag", List.of("a", "b c")));
	}

	private RunStartData startDataOf(@Nullable String accessKey, @Nullable String signatureHeader) {
		return reader.startDataOf(call, SignedBody.HELLO.bytes(), accessKey, signatureHeader);
	}

}
