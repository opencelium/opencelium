package io.opencelium.core.auth.session;

import java.nio.file.Path;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import io.opencelium.core.auth.OpenEndpoint;
import io.opencelium.core.auth.OpenPath;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.UserFixture;

import static org.assertj.core.api.Assertions.assertThat;

/// The list of the endpoints comes from the application, so a new endpoint is in these tests without a change here.
@MongoIntegrationTest
@AutoConfigureMockMvc
class ActiveUserIntegrationTest {

	private static final String LOCK = "{\"locked\": true}";

	private static final String UNLOCK = "{\"locked\": false}";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String OPEN_PATH = "/api/auth/oidc/providers";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ActiveUserIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	List<OpenEndpoint> openEndpoints;

	@Autowired
	ObjectProvider<OpenPath> openPaths;

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	RequestMappingHandlerMapping mappings;

	@Test
	void eachEndpointWithASessionJwtGivesAccessDeniedWhenTheUserIsLocked() {
		LoggedInUser user = aMember();
		change(user, LOCK);

		assertThat(endpointsWithAnotherAnswer(user, ActiveUserIntegrationTest::isAccessDenied)).isEmpty();
	}

	@Test
	void eachEndpointWithASessionJwtGivesAccessDeniedWhenTheUserIsALockedAdmin() {
		LoggedInUser admin = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		change(admin, LOCK);

		assertThat(endpointsWithAnotherAnswer(admin, ActiveUserIntegrationTest::isAccessDenied)).isEmpty();
	}

	@Test
	void eachEndpointWithASessionJwtGivesStatus401WithoutABodyWhenTheUserIsDeleted() {
		LoggedInUser user = aMember();
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId()))
			.as("the delete of the user").hasStatus(HttpStatus.NO_CONTENT);

		assertThat(endpointsWithAnotherAnswer(user, ActiveUserIntegrationTest::isTheAnswerWithoutAValidToken)).isEmpty();
	}

	@Test
	void meGivesTheDataOfTheUserWhenAnAdminRemovedTheLock() {
		LoggedInUser user = aMember();
		change(user, LOCK);
		LoginRequests.assertProblem(LoginRequests.me(mvc, user.sessionJwt()), HttpStatus.FORBIDDEN, ACCESS_DENIED);

		change(user, UNLOCK);

		assertThat(LoginRequests.me(mvc, user.sessionJwt())).hasStatusOk();
	}

	@Test
	void openEndpointGivesItsAnswerWhenTheTokenIsOfALockedUser() {
		LoggedInUser user = aMember();
		change(user, LOCK);

		assertThat(send(HttpMethod.GET, OPEN_PATH, user)).hasStatusOk();
	}

	/// The refresh and the logout get a refresh token, so the check of the session JWT must not answer them.
	@Test
	void refreshGivesSessionEndedAndLogoutPassesWhenTheUserIsLocked() {
		UserFixture.aUser("rita", "Rita-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, "rita", "Rita-Password-1");
		assertThat(login).as("the login before the lock").hasStatusOk();
		String userId = (String) UserRequests.fieldsOf(LoginRequests.me(mvc, LoginRequests.sessionJwtOf(login))).get("id");
		change(new LoggedInUser(userId, LoginRequests.sessionJwtOf(login)), LOCK);
		String refreshToken = LoginRequests.refreshTokenOf(login);

		LoginRequests.assertProblem(LoginRequests.refresh(mvc, refreshToken), HttpStatus.UNAUTHORIZED, "session-ended");
		assertThat(LoginRequests.logOut(mvc, refreshToken)).hasStatus(HttpStatus.NO_CONTENT);
	}

	private List<String> endpointsWithAnotherAnswer(LoggedInUser user, Predicate<MvcTestResult> expected) {
		List<Endpoint> endpoints = endpointsWithASessionJwt();
		assertThat(endpoints).as("the endpoints with a session JWT")
			.contains(new Endpoint(HttpMethod.GET, LoginRequests.ME_PATH),
					new Endpoint(HttpMethod.GET, "/api/workflows"),
					new Endpoint(HttpMethod.POST, "/api/connectors"));
		return endpoints.stream().flatMap(endpoint -> {
			MvcTestResult answer = send(endpoint.method(), endpoint.path().replaceAll("\\{[^}]+}", "unknown"), user);
			return expected.test(answer) ? Stream.empty()
					: Stream.of(endpoint + " gives " + answer.getResponse().getStatus());
		}).toList();
	}

	private List<Endpoint> endpointsWithASessionJwt() {
		return mappings.getHandlerMethods().keySet().stream()
			.flatMap(mapping -> mapping.getPatternValues().stream()
				.flatMap(path -> mapping.getMethodsCondition().getMethods().stream()
					.map(method -> new Endpoint(method.asHttpMethod(), path))))
			.filter(endpoint -> endpoint.path().startsWith(ApiPath.PREFIX + "/"))
			.filter(endpoint -> !FilterChainConfig.LOGIN_CODE_CHAIN_PATHS.contains(endpoint.path()))
			.filter(endpoint -> !FilterChainConfig.REFRESH_CHAIN_PATHS.contains(endpoint.path()))
			.filter(endpoint -> openEndpoints.stream()
				.noneMatch(open -> open.method().equals(endpoint.method()) && open.path().equals(endpoint.path())))
			.filter(endpoint -> openPaths.stream().noneMatch(open -> open.path().equals(endpoint.path())))
			.toList();
	}

	private MvcTestResult send(HttpMethod method, String path, LoggedInUser user) {
		return mvc.method(method).uri(path).header(HttpHeaders.AUTHORIZATION, "Bearer " + user.sessionJwt()).exchange();
	}

	private static boolean isAccessDenied(MvcTestResult answer) {
		return answer.getResponse().getStatus() == HttpStatus.FORBIDDEN.value()
				&& MediaType.APPLICATION_PROBLEM_JSON_VALUE.equals(answer.getResponse().getContentType())
				&& LoginRequests.bodyOf(answer).contains("\"code\":\"" + ACCESS_DENIED + "\"");
	}

	private static boolean isTheAnswerWithoutAValidToken(MvcTestResult answer) {
		return answer.getResponse().getStatus() == HttpStatus.UNAUTHORIZED.value()
				&& "Bearer".equals(answer.getResponse().getHeader(HttpHeaders.WWW_AUTHENTICATE))
				&& LoginRequests.bodyOf(answer).isEmpty();
	}

	private LoggedInUser aMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private void change(LoggedInUser user, String change) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(), change))
			.as("the change of the user").hasStatusOk();
	}

	private record Endpoint(HttpMethod method, String path) {
	}

}
