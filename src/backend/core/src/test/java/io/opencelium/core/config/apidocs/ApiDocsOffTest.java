package io.opencelium.core.config.apidocs;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With the default configuration core gives no part of the API documentation: a request without a token needs a
 * session JWT as each other request, and a request with a session JWT finds no endpoint.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ApiDocsOffTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ApiDocsOffTest.class, () -> dataDir);
	}

	/** The page of the Swagger UI library, at the path of the static resource handler of Spring Boot. */
	static final String WEBJAR_PAGE = "/webjars/swagger-ui/index.html";

	/** The same page at the path of the version of the library, also a path of the static resource handler. */
	static final String WEBJAR_PAGE_WITH_VERSION = "/webjars/swagger-ui/5.34.0/index.html";

	@Autowired
	MockMvcTester mvc;

	@ParameterizedTest
	@ValueSource(strings = { "/api/docs", "/api/docs.yaml", "/api/docs/ui", "/api/docs/swagger-ui/index.html",
			"/api/docs/swagger-config" })
	void aRequestWithoutATokenGetsNoPartOfTheApiDocumentation(String path) {
		assertThat(mvc.get().uri(path).exchange()).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@ParameterizedTest
	@ValueSource(strings = { "/api/docs", "/api/docs.yaml", "/api/docs/ui", "/api/docs/swagger-ui/index.html",
			"/api/docs/swagger-config", WEBJAR_PAGE, WEBJAR_PAGE_WITH_VERSION })
	void aRequestWithASessionJwtFindsNoPartOfTheApiDocumentation(String path) {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		assertThat(mvc.get().uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange())
			.hasStatus(HttpStatus.NOT_FOUND);
	}

	/** The YAML parser of the library of the API documentation reads no body: the login refuses it as not JSON. */
	@Test
	void coreReadsNoYamlBody() {
		MvcTestResult login = mvc.post().uri(LoginRequests.LOGIN_PATH).contentType(MediaType.APPLICATION_YAML)
			.content("username: admin\npassword: wrong\n").exchange();

		assertThat(login).hasStatus(HttpStatus.BAD_REQUEST);
		assertThat(login).bodyJson().extractingPath("$.code").isEqualTo("bad-request");
	}

	@Test
	void coreWritesNoYamlBody() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		assertThat(mvc.get().uri(LoginRequests.ME_PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.accept(MediaType.APPLICATION_YAML).exchange()).hasStatus(HttpStatus.NOT_ACCEPTABLE);
	}

}
