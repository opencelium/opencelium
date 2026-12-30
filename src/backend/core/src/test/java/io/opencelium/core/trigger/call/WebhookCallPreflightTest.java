package io.opencelium.core.trigger.call;

import java.nio.file.Path;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/// A browser sends an OPTIONS request with these 2 headers before a call from a page of another origin. The mappings of
/// Spring answer such a request in another way than each other OPTIONS request.
@MongoIntegrationTest
@AutoConfigureMockMvc
class WebhookCallPreflightTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookCallPreflightTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@ParameterizedTest(name = "{0}")
	@CsvSource({ "/api/webhooks/no-webhook/call, POST", "/api/webhooks/no-webhook/call/any, 'GET, POST'" })
	void callGives405WhenABrowserSendsAPreflightRequest(String path, String allowed) {
		MvcTestResult preflight = mvc.options()
			.uri(path)
			.header(HttpHeaders.ORIGIN, "https://other.example")
			.header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
			.exchange();

		LoginRequests.assertProblem(preflight, HttpStatus.METHOD_NOT_ALLOWED, "method-not-allowed");
		assertThat(preflight).hasHeader(HttpHeaders.ALLOW, allowed);
	}

}
