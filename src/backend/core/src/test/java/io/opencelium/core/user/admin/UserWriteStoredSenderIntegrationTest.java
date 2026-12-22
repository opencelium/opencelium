package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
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
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.UserRequests;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The body of a make and of a change of an OpenCelium user can arrive a long time after core examined its sender. An
 * OpenCelium user with the role {@code ADMIN} stays after the session JWT of the sender expires, so core reads the
 * sender from the database again directly before it keeps the OpenCelium user. An admin who is deleted while the body
 * arrives gets the status code 401, the header {@code WWW-Authenticate} and no body, as for a request without a valid
 * token. An admin who is locked or who loses the role {@code ADMIN} at that time gets {@code access-denied}. Core then
 * makes no OpenCelium user and changes none, and no response has a generated password.
 * <p>
 * Each case logs in its own admin. The default admin deletes, locks or changes that admin after the method security let
 * the request pass and before core gets the first byte of the body.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
class UserWriteStoredSenderIntegrationTest {

	private static final String LOCK = "{\"locked\": true}";

	private static final String NO_ADMIN_ROLE = "{\"roles\": [\"MEMBER\"]}";

	private static final String GIVE_THE_ADMIN_ROLE = "{\"roles\": [\"ADMIN\"]}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UserWriteStoredSenderIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	StepBeforeTheBody body;

	private final String username = "new-" + UUID.randomUUID();

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	@Test
	void makeGivesStatus401WithoutABodyAndMakesNoUserWhenTheAdminIsDeletedWhileTheBodyArrives() {
		LoggedInUser admin = logInANewAdmin();
		body.set(() -> delete(admin));

		MvcTestResult make = UserRequests.make(mvc, admin.sessionJwt(), aNewAdmin());

		assertDeletedSenderAnswer(make);
		assertNoUserHasTheUsername();
	}

	@ParameterizedTest
	@ValueSource(strings = { LOCK, NO_ADMIN_ROLE })
	void makeGivesAccessDeniedAndMakesNoUserWhenTheAdminLosesItsAccessWhileTheBodyArrives(String loss) {
		LoggedInUser admin = logInANewAdmin();
		body.set(() -> change(admin, loss));

		MvcTestResult make = UserRequests.make(mvc, admin.sessionJwt(), aNewAdmin());

		LoginRequests.assertProblem(make, HttpStatus.FORBIDDEN, "access-denied");
		assertNoUserHasTheUsername();
	}

	@Test
	void changeGivesStatus401WithoutABodyAndChangesNoUserWhenTheAdminIsDeletedWhileTheBodyArrives() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser user = logInANewMember();
		Map<String, Object> userBefore = itemOf(user);
		body.set(() -> delete(admin));

		MvcTestResult change = UserRequests.change(mvc, admin.sessionJwt(), user.userId(), GIVE_THE_ADMIN_ROLE);

		assertDeletedSenderAnswer(change);
		assertThat(itemOf(user)).as("the user data after the request").isEqualTo(userBefore);
	}

	@ParameterizedTest
	@ValueSource(strings = { LOCK, NO_ADMIN_ROLE })
	void changeGivesAccessDeniedAndChangesNoUserWhenTheAdminLosesItsAccessWhileTheBodyArrives(String loss) {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser user = logInANewMember();
		Map<String, Object> userBefore = itemOf(user);
		body.set(() -> change(admin, loss));

		MvcTestResult change = UserRequests.change(mvc, admin.sessionJwt(), user.userId(), GIVE_THE_ADMIN_ROLE);

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(itemOf(user)).as("the user data after the request").isEqualTo(userBefore);
	}

	/** The bodies of the refused requests are valid, so that only the sender is the cause of a refusal. */
	@Test
	void makeAndChangeKeepTheUserWhenTheAdminIsStillAnUnlockedAdminAfterTheBodyArrived() {
		LoggedInUser admin = logInANewAdmin();
		LoggedInUser user = logInANewMember();

		body.set(() -> {
		});
		assertThat(UserRequests.make(mvc, admin.sessionJwt(), aNewAdmin())).hasStatus(HttpStatus.CREATED);
		assertThat(body.isWaiting()).as("the step of the make still waits for the body").isFalse();
		body.set(() -> {
		});
		assertThat(UserRequests.change(mvc, admin.sessionJwt(), user.userId(), GIVE_THE_ADMIN_ROLE)).hasStatusOk();
		assertThat(body.isWaiting()).as("the step of the change still waits for the body").isFalse();

		assertThat(itemOf(user)).containsEntry(UserRequests.ROLES, List.of(Roles.ADMIN));
	}

	private String aNewAdmin() {
		return UserRequests
			.jsonBody(Map.of(UserRequests.USERNAME, username, UserRequests.ROLES, List.of(Roles.ADMIN)));
	}

	private void assertNoUserHasTheUsername() {
		assertThat(users()).as("the usernames of the tenant")
			.extracting(item -> item.get(UserRequests.USERNAME))
			.isNotEmpty()
			.doesNotContain(username);
	}

	private Map<String, Object> itemOf(LoggedInUser user) {
		return users().stream()
			.filter(item -> user.userId().equals(item.get(UserRequests.ID)))
			.findFirst()
			.orElseThrow();
	}

	private List<Map<String, Object>> users() {
		return UserRequests.itemsOf(UserRequests.list(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc)));
	}

	private LoggedInUser logInANewAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private LoggedInUser logInANewMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private void delete(LoggedInUser user) {
		assertThat(UserRequests.delete(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId()))
			.as("the delete of the admin").hasStatus(HttpStatus.NO_CONTENT);
	}

	private void change(LoggedInUser user, String body) {
		assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), user.userId(), body))
			.as("the change of the admin").hasStatusOk();
	}

	/** The answer to a request without a valid token: 401, the header {@code WWW-Authenticate} and no body. */
	private static void assertDeletedSenderAnswer(MvcTestResult answer) {
		assertThat(answer).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(answer).bodyText().isEmpty();
	}

}
