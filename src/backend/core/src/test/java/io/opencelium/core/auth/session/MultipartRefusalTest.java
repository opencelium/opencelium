package io.opencelium.core.auth.session;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Only the upload of invoker files takes a multipart request. The servlet container keeps a whole multipart body of up to
 * 20 MB in memory when anything asks the request for a parameter, and Spring does so to find the endpoint of many
 * requests. So an OpenCelium user with many such requests could fill the memory of core. Each filter chain refuses a
 * multipart request to another endpoint with the status code 415 and {@code unsupported-media-type}, before anything
 * reads the body.
 * <p>
 * The endpoints come from the application, so a new endpoint is in the test without a change of it. The tests of
 * the body that does not arrive and of the error page run with Tomcat, because MockMvc has no servlet container.
 */
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Timeout(60)
class MultipartRefusalTest {

	private static final String FORM_DATA = "multipart/form-data; boundary=oc";

	private static final String BODY = "--oc\r\nContent-Disposition: form-data; name=\"files\"; filename=\"a.xml\"\r\n"
			+ "\r\n<invoker/>\r\n--oc--\r\n";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, MultipartRefusalTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping endpoints;

	@Test
	void requestGivesUnsupportedMediaTypeWhenAnEndpointOtherThanTheUploadGetsAMultipartBody() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		assertThat(endpoints.getHandlerMethods().keySet()).as("the endpoints").isNotEmpty().allSatisfy(endpoint -> {
			for (HttpMethod method : methodsOf(endpoint)) {
				for (String path : endpoint.getPatternValues()) {
					if (!method.equals(HttpMethod.POST) || !path.equals(InvokerRequests.PATH)) {
						assertRefused(method, path.replaceAll("\\{[^}]+}", "any"), sessionJwt);
					}
				}
			}
		});
	}

	@Test
	void requestGivesUnsupportedMediaTypeWhenNoEndpointHasThePath() {
		assertRefused(HttpMethod.POST, "/api/unknown", LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));
	}

	@ParameterizedTest(name = "GET {0}")
	@ValueSource(strings = { "/api/workflows", "/api/workflows/any", "/api/invokers", "/api/connectors",
			"/api/global-variables", LoginRequests.REFRESH_PATH })
	void requestGivesUnsupportedMediaTypeAtOnceWhenTheMultipartBodyDoesNotArrive(String path) throws IOException {
		MvcTestResult login = LoginRequests.logInAsTheDefaultAdmin(mvc);
		String token = path.equals(LoginRequests.REFRESH_PATH) ? LoginRequests.refreshTokenOf(login)
				: LoginRequests.sessionJwtOf(login);

		int status = new HttpCalls(port).statusOfAMultipartRequestWithoutItsEnd(token, "GET", path,
				Duration.ofSeconds(4));

		assertThat(status).as("the status code").isEqualTo(415);
	}

	/** The servlet container writes this response: it sends the request again, with its media type, to the error page. */
	@Test
	void uploadGivesTheStatusCodeOfItsFailureWhenTheErrorPageAnswers() throws Exception {
		HttpRequest upload = HttpRequest
			.newBuilder(URI.create("http://" + HttpCalls.SERVER_ADDRESS + ":" + port + InvokerRequests.PATH))
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + LoginRequests.sessionJwtOfTheDefaultAdmin(mvc))
			.header(HttpHeaders.CONTENT_TYPE, FORM_DATA)
			.header(HttpHeaders.ACCEPT, "image/png")
			.POST(HttpRequest.BodyPublishers.ofString(BODY))
			.build();

		try (HttpClient client = HttpClient.newHttpClient()) {
			assertThat(client.send(upload, HttpResponse.BodyHandlers.discarding()).statusCode()).as("the status code")
				.isEqualTo(406);
		}
	}

	private void assertRefused(HttpMethod method, String path, String token) {
		MvcTestResult response = mvc.method(method)
			.uri(path)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.header(HttpHeaders.CONTENT_TYPE, FORM_DATA)
			.content(BODY)
			.exchange();

		assertThat(response).as("%s %s", method, path).hasStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
		LoginRequests.assertProblem(response, HttpStatus.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type");
	}

	/** An endpoint without a method takes each one. */
	private static List<HttpMethod> methodsOf(RequestMappingInfo endpoint) {
		Set<RequestMethod> methods = endpoint.getMethodsCondition().getMethods();
		return methods.isEmpty() ? List.of(HttpMethod.GET, HttpMethod.POST)
				: methods.stream().map(RequestMethod::asHttpMethod).toList();
	}

}
