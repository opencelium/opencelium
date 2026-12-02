package io.opencelium.core.auth.session;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The main security filter chain opens the endpoints that the application declares, and no other. This list is the
 * complete one: a new open endpoint changes this test, so a review sees each endpoint that needs no session JWT.
 */
@MongoIntegrationTest
class OpenEndpointsTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OpenEndpointsTest.class, () -> dataDir);
	}

	@Autowired
	List<OpenEndpoint> openEndpoints;

	@Test
	void openEndpointsAreOnlyTheFiveEndpointsOfALoginWhenTheApplicationStarts() {
		assertThat(openEndpoints).containsExactlyInAnyOrder(new OpenEndpoint(HttpMethod.POST, "/api/auth"),
				new OpenEndpoint(HttpMethod.POST, "/api/auth/totp/login"),
				new OpenEndpoint(HttpMethod.GET, "/api/auth/oidc/providers"),
				new OpenEndpoint(HttpMethod.GET, "/api/auth/oidc/{providerId}/login"),
				new OpenEndpoint(HttpMethod.GET, "/api/auth/oidc/{providerId}/callback"));
	}

}
