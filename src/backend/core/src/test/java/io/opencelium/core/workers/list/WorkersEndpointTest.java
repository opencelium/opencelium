package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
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
import io.opencelium.core.testsupport.TestWorker;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.core.workers.broker.HeartbeatListener;

import static org.assertj.core.api.Assertions.assertThat;

/// Only an installation admin uses the worker list. An installation without a broker has no broker connection, and this is no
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

	@Autowired
	HeartbeatListener heartbeats;

	@Autowired
	MongoTemplate mongo;

	@TempDir
	Path tmp;

	@AfterEach
	void removeTheWorkers() {
		mongo.getCollection("workers").deleteMany(new Document());
	}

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

	@ParameterizedTest
	@MethodSource("rolesWithoutAdmin")
	void addAndRemoveGiveAccessDeniedAndChangeNothingWhenTheUserHasNoAdminRole(List<String> roles) {
		String workerId = aNewWorker();
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents,
				roles.toArray(String[]::new));

		MvcTestResult add = WorkerRequests.add(mvc, user.sessionJwt(), workerId);
		MvcTestResult remove = WorkerRequests.remove(mvc, user.sessionJwt(), workerId);

		LoginRequests.assertProblem(add, HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(remove, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(stateOf(workerId)).as("the state after the refused requests").isEqualTo(WorkerRequests.NEW);
	}

	@Test
	void addAndRemoveGiveAccessDeniedAndChangeNothingWhenTheAdminLostTheRoleAfterItsLogin() {
		String workerId = aNewWorker();
		LoggedInUser user = LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
		UserRequests.changeAsTheDefaultAdmin(mvc, user, "{\"roles\": [\"MEMBER\"]}");

		MvcTestResult add = WorkerRequests.add(mvc, user.sessionJwt(), workerId);
		MvcTestResult remove = WorkerRequests.remove(mvc, user.sessionJwt(), workerId);

		LoginRequests.assertProblem(add, HttpStatus.FORBIDDEN, "access-denied");
		LoginRequests.assertProblem(remove, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(stateOf(workerId)).as("the state after the refused requests").isEqualTo(WorkerRequests.NEW);
	}

	/// The worker is not in the list any more, also when 2 admins remove it at the same time.
	@Test
	void addAndRemoveGiveWorkerNotFoundWhenTheListDoesNotHaveTheWorker() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workerId = aNewWorker();
		assertThat(WorkerRequests.remove(mvc, admin, workerId)).as("the first remove").hasStatus2xxSuccessful();

		for (String unknown : List.of(workerId, "0".repeat(64), "worker-1")) {
			LoginRequests.assertProblem(WorkerRequests.add(mvc, admin, unknown), HttpStatus.NOT_FOUND, "worker-not-found");
			LoginRequests.assertProblem(WorkerRequests.remove(mvc, admin, unknown), HttpStatus.NOT_FOUND,
					"worker-not-found");
		}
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

	/// The list takes the heartbeat directly, because this class has no broker. Gives the worker ID.
	private String aNewWorker() {
		TestWorker worker = TestWorker.in(tmp, "worker-1", "1.2.0");
		heartbeats.read(worker.heartbeat(1));
		assertThat(stateOf(worker.id())).as("the state before the requests").isEqualTo(WorkerRequests.NEW);
		return worker.id();
	}

	private Object stateOf(String workerId) {
		return WorkerRequests.stateOf(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workerId);
	}

}
