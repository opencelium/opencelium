package io.opencelium.core.auth.session;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.auth.OpenPath;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An endpoint that needs no session JWT takes no multipart request. The main security filter chain refuses a request
 * with a {@code multipart/} media type to each open endpoint with the status code 415 and the error
 * {@code unsupported-media-type}, before anything reads a parameter or a part: the servlet container reads a whole
 * multipart body into memory then, and a caller without a token must not make it do so. The refusal does not depend on
 * the method, on the case of the media type, on a space before it or on the multipart subtype. A request with another
 * media type to an open endpoint, and a multipart request to the upload of invoker files, are not refused as multipart:
 * the first reaches its endpoint, and the second gets the answer to a request without a token.
 * <p>
 * The test sends the body as a plain body with the header of the media type, because the chain reads only that
 * header. The open endpoints come from the application, so a new open endpoint is in the test without a change of it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class OpenEndpointMultipartTest {

	private static final String FORM_DATA = "multipart/form-data; boundary=oc";

	private static final byte[] BODY = ("--oc\r\nContent-Disposition: form-data; name=\"files\"; filename=\"a.xml\"\r\n"
			+ "\r\n<invoker/>\r\n--oc--\r\n").getBytes(StandardCharsets.US_ASCII);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OpenEndpointMultipartTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	List<OpenEndpoint> openEndpoints;

	@Autowired
	ObjectProvider<OpenPath> openPaths;

	@Test
	void requestGivesUnsupportedMediaTypeWhenAnOpenEndpointGetsAMultipartBodyWithoutAToken() {
		assertThat(openEndpoints).as("the open endpoints").isNotEmpty().allSatisfy(endpoint -> {
			MvcTestResult response = send(endpoint.method(), concrete(endpoint.path()), FORM_DATA);

			LoginRequests.assertProblem(response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
			assertThat(response.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).as("the challenge").isNull();
		});
	}

	/** The value in the path of an open path can be a secret, so the response must not repeat it. */
	@Test
	void requestGivesUnsupportedMediaTypeWithoutTheValueOfItsPathWhenAnOpenPathGetsAMultipartBody() {
		assertThat(openPaths.stream()).as("the open paths").isNotEmpty().allSatisfy(open -> {
			String value = "value-" + UUID.randomUUID();

			MvcTestResult response = send(HttpMethod.POST, open.path().replaceAll("\\{[^}]+}", value), FORM_DATA);

			LoginRequests.assertProblem(response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
			assertThat(LoginRequests.bodyOf(response)).as("the body of the response").doesNotContain(value);
		});
	}

	@ParameterizedTest(name = "[{0}]")
	@ValueSource(strings = { "Multipart/Mixed; boundary=oc", " multipart/form-data; boundary=oc" })
	void requestGivesUnsupportedMediaTypeWhenTheMediaTypeIsAMultipartTypeInAnotherForm(String mediaType) {
		MvcTestResult response = send(HttpMethod.POST, LoginRequests.LOGIN_PATH, mediaType);

		LoginRequests.assertProblem(response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
	}

	@Test
	void requestReachesTheEndpointWhenAnOpenEndpointGetsAJsonBody() {
		MvcTestResult response = LoginRequests.logIn(mvc, "nobody-" + UUID.randomUUID(), "Wrong-Password-1");

		LoginRequests.assertProblem(response, HttpStatus.UNAUTHORIZED, "invalid-credentials");
	}

	@Test
	void requestGivesTheAnswerOfARequestWithoutATokenWhenTheUploadGetsAMultipartBody() {
		MvcTestResult response = send(HttpMethod.POST, InvokerRequests.PATH, FORM_DATA);

		assertThat(response).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(response.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE)).as("the challenge")
			.isEqualTo("Bearer");
	}

	private MvcTestResult send(HttpMethod method, String path, String mediaType) {
		return mvc.method(method).uri(path).header(HttpHeaders.CONTENT_TYPE, mediaType).content(BODY).exchange();
	}

	/** The path of an open endpoint with a value for each path variable. */
	private static String concrete(String path) {
		return path.replaceAll("\\{[^}]+}", "any");
	}

}
