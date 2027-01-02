package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkerRequests;

import static org.assertj.core.api.Assertions.assertThat;

/// Only an installation admin reads the worker list. An installation without a broker has no broker connection, and this is no
/// failure.
@MongoIntegrationTest
@AutoConfigureMockMvc
class WorkersEndpointTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WorkersEndpointTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	static Stream<List<String>> rolesWithoutAdmin() {
		return Stream.of(List.of(), List.of(Roles.MEMBER));
	}

	@ParameterizedTest
	@MethodSource("rolesWithoutAdmin")
	void getGivesAccessDeniedWhenTheUserHasNoAdminRole(List<String> roles) {
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents,
				roles.toArray(String[]::new));

		MvcTestResult list = WorkerRequests.list(mvc, user.sessionJwt());

		LoginRequests.assertProblem(list, HttpStatus.FORBIDDEN, "access-denied");
	}

	@Test
	void getGivesAccessDeniedWhenTheAdminLostTheRoleAfterItsLogin() {
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		UserRequests.changeAsTheDefaultAdmin(mvc, user, "{\"roles\": [\"MEMBER\"]}");

		MvcTestResult list = WorkerRequests.list(mvc, user.sessionJwt());

		LoginRequests.assertProblem(list, HttpStatus.FORBIDDEN, "access-denied");
	}

	@Test
	void getGivesNotSetWithoutAWarningWhenTheSettingsHaveNoBroker() {
		MvcTestResult list = WorkerRequests.list(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(WorkerRequests.brokerOf(list)).containsEntry(WorkerRequests.STATE, "not-set")
			.doesNotContainValue("without-tls");
	}

	@Test
	void getGivesAnEmptyListWhenNoWorkerSentAHeartbeat() {
		MvcTestResult list = WorkerRequests.list(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(WorkerRequests.workersOf(list)).isEmpty();
	}

}
