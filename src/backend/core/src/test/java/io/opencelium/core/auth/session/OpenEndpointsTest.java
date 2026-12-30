package io.opencelium.core.auth.session;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The main security filter chain opens the endpoints that the application declares, and no other. This list is the
 * complete one: a new open endpoint changes this test, so a review sees each endpoint that needs no session JWT.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class OpenEndpointsTest {

	private static final List<HttpMethod> METHODS = List.of(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.POST,
			HttpMethod.PUT, HttpMethod.PATCH, HttpMethod.DELETE, HttpMethod.OPTIONS);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OpenEndpointsTest.class, () -> dataDir);
	}

	@Autowired
	List<OpenEndpoint> openEndpoints;

	@Autowired
	ObjectProvider<OpenPath> openPaths;

	@Autowired
	MockMvcTester mvc;

	@Test
	void openEndpointsAreOnlyTheFiveEndpointsOfALoginWhenTheApplicationStarts() {
		assertThat(openEndpoints).containsExactlyInAnyOrder(new OpenEndpoint(HttpMethod.POST, "/api/auth"),
				new OpenEndpoint(HttpMethod.POST, "/api/auth/totp/login"),
				new OpenEndpoint(HttpMethod.GET, "/api/auth/oidc/providers"),
				new OpenEndpoint(HttpMethod.GET, "/api/auth/oidc/{providerId}/login"),
				new OpenEndpoint(HttpMethod.GET, "/api/auth/oidc/{providerId}/callback"));
	}

	@Test
	void openPathsAreOnlyTheTwoPathsOfACallOfAWebhookWhenTheApplicationStarts() {
		assertThat(openPaths.stream()).containsExactlyInAnyOrder(new OpenPath("/api/webhooks/{key}/call"),
				new OpenPath("/api/webhooks/{key}/call/{accessKey}"));
	}

	@Test
	void eachOtherPathBelowTheWebhooksNeedsASessionJwtWhenThe2PathsOfACallNeedNone() {
		assertThat(List.of("/api/webhooks/7c20e1/call", "/api/webhooks/7c20e1/call/no-access-key"))
			.allSatisfy(path -> assertThat(METHODS)
				.allSatisfy(method -> assertThat(isRefusedWithoutASessionJwt(method, path)).as("%s %s", method, path)
					.isFalse()));

		assertThat(List.of("/api/webhooks", "/api/webhooks/7c20e1", "/api/webhooks/7c20e1/access-key",
				"/api/webhooks/7c20e1/signature-key", "/api/webhooks/7c20e1/calls", "/api/webhooks/7c20e1/call/",
				"/api/webhooks/call", "/api/webhooks/7c20e1/access-key/call",
				"/api/webhooks/7c20e1/call/no-access-key/more"))
			.allSatisfy(path -> assertThat(METHODS)
				.allSatisfy(method -> assertThat(isRefusedWithoutASessionJwt(method, path)).as("%s %s", method, path)
					.isTrue()));
	}

	private boolean isRefusedWithoutASessionJwt(HttpMethod method, String path) {
		MvcTestResult response = mvc.method(method).uri(path).exchange();
		return response.getResponse().getStatus() == HttpStatus.UNAUTHORIZED.value()
				&& "Bearer".equals(response.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE));
	}

}
