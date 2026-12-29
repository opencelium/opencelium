package io.opencelium.core.authz;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.StepBeforeTheBody;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An ACL entry stays after the session JWT of its sender expires, so the rule "tenant admin" reads the sender from the
 * database for the read and the change of the ACL entries of an invoker, a connector and a workflow. A deleted sender
 * gets the status code 401, the header {@code WWW-Authenticate} and no body, as for a request without a valid token,
 * also for a key that no resource has. A locked admin gets 403 and {@code access-denied}. An OpenCelium user who lost
 * the role {@code ADMIN} after the login has only the access level of the owner and the ACL entries: without one the
 * resource does not exist for it, a lower access level gives {@code access-denied}, and the owner still shares its own
 * resource. An admin without an ACL entry that gets a lock while the body of the change arrives gets the same answer as
 * for an unknown key. A refused change changes no ACL entry.
 * <p>
 * Each case logs in its own admin and its own owner of a resource. Then the default admin deletes, locks or changes the
 * admin of the case through the endpoints of the OpenCelium users.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@Import(StepBeforeTheBody.class)
class AccessEntriesStoredSenderIntegrationTest {

	private static final String LOCK = "{\"locked\": true}";

	private static final String NO_ADMIN_ROLE = "{\"roles\": [\"MEMBER\"]}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, AccessEntriesStoredSenderIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	StepBeforeTheBody body;

	@AfterEach
	void removeTheStep() {
		body.clear();
	}

	@ParameterizedTest
	@EnumSource
	void shareGivesStatus401WithoutABodyAndChangesNoEntryWhenTheAdminWasDeletedAfterItsLogin(Kind kind) {
		Resource resource = aResource(kind);
		LoggedInUser admin = logInANewAdmin();
		String receiver = usernameOf(logInANewMember());
		delete(admin);

		MvcTestResult share = kind.share(mvc, admin, resource.key(), InvokerRequests.shareBody(receiver, "admin"));

		assertDeletedSenderAnswer(share);
		assertNoEntry(resource);
	}

	/** The answer to a deleted sender is the same for each key, so it does not show which keys the tenant has. */
	@ParameterizedTest
	@EnumSource
	void readAccessAndShareGiveStatus401WithoutABodyWhenTheSenderWasDeletedAndNoResourceHasTheKey(Kind kind) {
		String unknownKey = unknownKey();
		LoggedInUser member = logInANewMember();
		LoggedInUser admin = logInANewAdmin();
		String receiver = usernameOf(logInANewMember());
		delete(member);
		delete(admin);

		for (LoggedInUser sender : List.of(member, admin)) {
			assertDeletedSenderAnswer(kind.readAccess(mvc, sender, unknownKey));
			assertDeletedSenderAnswer(kind.share(mvc, sender, unknownKey, InvokerRequests.shareBody(receiver, "view")));
		}
	}

	@ParameterizedTest
	@EnumSource
	void shareGivesAccessDeniedAndChangesNoEntryWhenTheAdminWasLockedAfterItsLogin(Kind kind) {
		Resource resource = aResource(kind);
		LoggedInUser admin = logInANewAdmin();
		String receiver = usernameOf(logInANewMember());
		change(admin, LOCK);

		MvcTestResult share = kind.share(mvc, admin, resource.key(), InvokerRequests.shareBody(receiver, "admin"));

		LoginRequests.assertProblem(share, HttpStatus.FORBIDDEN, "access-denied");
		assertNoEntry(resource);
	}

	@ParameterizedTest
	@EnumSource
	void shareGivesTheErrorOfAnUnknownKeyAndChangesNoEntryWhenTheAdminWithoutItsRoleNamesItself(Kind kind) {
		Resource resource = aResource(kind);
		LoggedInUser admin = logInANewAdmin();
		String username = usernameOf(admin);
		change(admin, NO_ADMIN_ROLE);

		MvcTestResult share = kind.share(mvc, admin, resource.key(), InvokerRequests.shareBody(username, "admin"));

		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, kind.notFound);
		assertNoEntry(resource);
	}

	@ParameterizedTest
	@EnumSource
	void shareGivesAccessDeniedAndChangesNoEntryWhenTheAdminWithoutItsRoleHasOnlyTheLevelView(Kind kind) {
		Resource resource = aResource(kind);
		assertThat(kind.share(mvc, resource.owner(), resource.key(), InvokerRequests.shareWithEveryoneBody("view")))
			.as("the share with each OpenCelium user").hasStatusOk();
		String entriesBefore = entriesOf(resource);
		LoggedInUser admin = logInANewAdmin();
		String username = usernameOf(admin);
		change(admin, NO_ADMIN_ROLE);

		MvcTestResult share = kind.share(mvc, admin, resource.key(), InvokerRequests.shareBody(username, "admin"));

		LoginRequests.assertProblem(share, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(entriesOf(resource)).as("the ACL entries").isEqualTo(entriesBefore);
	}

	@ParameterizedTest
	@EnumSource
	void shareGivesStatus401WithoutABodyAndChangesNoEntryWhenTheAdminIsDeletedWhileTheBodyArrives(Kind kind) {
		Resource resource = aResource(kind);
		LoggedInUser admin = logInANewAdmin();
		String receiver = usernameOf(logInANewMember());
		body.set(() -> delete(admin));

		MvcTestResult share = kind.share(mvc, admin, resource.key(), InvokerRequests.shareBody(receiver, "admin"));

		assertThat(body.isWaiting()).as("the delete still waits for the body").isFalse();
		assertDeletedSenderAnswer(share);
		assertNoEntry(resource);
	}

	@ParameterizedTest
	@EnumSource
	void shareGivesTheErrorOfAnUnknownKeyAndChangesNoEntryWhenTheAdminIsLockedWhileTheBodyArrives(Kind kind) {
		Resource resource = aResource(kind);
		LoggedInUser admin = logInANewAdmin();
		String receiver = usernameOf(logInANewMember());
		body.set(() -> change(admin, LOCK));

		MvcTestResult share = kind.share(mvc, admin, resource.key(), InvokerRequests.shareBody(receiver, "admin"));

		LoginRequests.assertProblem(share, HttpStatus.NOT_FOUND, kind.notFound);
		assertNoEntry(resource);
	}

	@ParameterizedTest
	@EnumSource
	void readAccessGivesStatus401WithoutABodyWhenTheAdminWasDeletedAfterItsLogin(Kind kind) {
		Resource resource = aResource(kind);
		LoggedInUser admin = logInANewAdmin();
		delete(admin);

		assertDeletedSenderAnswer(kind.readAccess(mvc, admin, resource.key()));
	}

	@ParameterizedTest
	@EnumSource
	void readAccessGivesTheErrorOfAnUnknownKeyWhenTheAdminLostTheRoleAfterItsLogin(Kind kind) {
		Resource resource = aResource(kind);
		LoggedInUser admin = logInANewAdmin();
		change(admin, NO_ADMIN_ROLE);

		LoginRequests.assertProblem(kind.readAccess(mvc, admin, resource.key()), HttpStatus.NOT_FOUND, kind.notFound);
	}

	/** The body of the refused changes is valid, so that only the sender is the cause of a refusal. */
	@ParameterizedTest
	@EnumSource
	void shareSetsTheEntryWhenTheAdminIsStillAnUnlockedAdmin(Kind kind) {
		Resource resource = aResource(kind);
		LoggedInUser admin = logInANewAdmin();
		String receiver = usernameOf(logInANewMember());

		assertThat(kind.share(mvc, admin, resource.key(), InvokerRequests.shareBody(receiver, "admin"))).hasStatusOk();

		assertThat(entriesOf(resource)).as("the ACL entries").contains(receiver);
	}

	/** The access level of the owner does not come from the rule "tenant admin", so a removed role takes nothing. */
	@ParameterizedTest
	@EnumSource
	void shareSetsTheEntryWhenTheOwnerLostTheAdminRoleAfterItsLogin(Kind kind) {
		LoggedInUser owner = logInANewAdmin();
		Resource resource = aResourceOf(owner, kind);
		String receiver = usernameOf(logInANewMember());
		change(owner, NO_ADMIN_ROLE);

		assertThat(kind.share(mvc, owner, resource.key(), InvokerRequests.shareBody(receiver, "view"))).hasStatusOk();

		assertThat(entriesOf(resource)).as("the ACL entries").contains(receiver);
	}

	/** A resource of a new OpenCelium user with the role {@code MEMBER}, without an ACL entry. */
	private Resource aResource(Kind kind) {
		return aResourceOf(logInANewMember(), kind);
	}

	private Resource aResourceOf(LoggedInUser owner, Kind kind) {
		if (kind == Kind.WORKFLOW) {
			return new Resource(kind, owner, WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(),
					WorkflowFixture.withRequestBody("\"No reference\""))));
		}
		String invokerKey = InvokerChanges.upload(mvc, owner, "connector-desk.xml", InvokerFiles.connectorExample());
		if (kind == Kind.INVOKER) {
			return new Resource(kind, owner, invokerKey);
		}
		MvcTestResult make = ConnectorRequests.make(mvc, owner.sessionJwt(), ConnectorRequests
			.body("Desk Prod", invokerKey, Map.of("url", "https://desk.example.org", "apiKey", "Key-" + UUID.randomUUID()))
			.toString());
		return new Resource(kind, owner, ConnectorRequests.keyOf(make));
	}

	/** The body with the owner and the ACL entries, as the owner reads them. */
	private String entriesOf(Resource resource) {
		MvcTestResult read = resource.kind().readAccess(mvc, resource.owner(), resource.key());
		assertThat(read).as("the read of the ACL entries by the owner").hasStatusOk();
		return LoginRequests.bodyOf(read);
	}

	private void assertNoEntry(Resource resource) {
		assertThat(resource.kind().readAccess(mvc, resource.owner(), resource.key())).hasStatusOk()
			.bodyJson()
			.extractingPath("$.entries")
			.asArray()
			.as("the ACL entries")
			.isEmpty();
	}

	/** A key of the form of core that no resource has: a random value of 128 bits in base64url. */
	private static String unknownKey() {
		UUID random = UUID.randomUUID();
		byte[] bytes = ByteBuffer.allocate(16)
			.putLong(random.getMostSignificantBits())
			.putLong(random.getLeastSignificantBits())
			.array();
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private LoggedInUser logInANewAdmin() {
		return LoginRequests.logInANewUserWithRoles(mvc, tenantRunner, documents, Roles.ADMIN);
	}

	private LoggedInUser logInANewMember() {
		return LoginRequests.logInANewUser(mvc, tenantRunner, documents);
	}

	private String usernameOf(LoggedInUser user) {
		return UserRequests.itemsOf(UserRequests.list(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc)))
			.stream()
			.filter(item -> user.userId().equals(item.get(UserRequests.ID)))
			.map(item -> (String) item.get(UserRequests.USERNAME))
			.findFirst()
			.orElseThrow();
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

	/** The resources with ACL entries: each has its own endpoints and the same form of the body. */
	enum Kind {

		INVOKER("invoker-not-found") {

			@Override
			MvcTestResult share(MockMvcTester mvc, LoggedInUser sender, String key, String body) {
				return InvokerRequests.share(mvc, sender.sessionJwt(), key, body);
			}

			@Override
			MvcTestResult readAccess(MockMvcTester mvc, LoggedInUser sender, String key) {
				return InvokerRequests.readAccess(mvc, sender.sessionJwt(), key);
			}

		},

		CONNECTOR("connector-not-found") {

			@Override
			MvcTestResult share(MockMvcTester mvc, LoggedInUser sender, String key, String body) {
				return ConnectorRequests.share(mvc, sender.sessionJwt(), key, body);
			}

			@Override
			MvcTestResult readAccess(MockMvcTester mvc, LoggedInUser sender, String key) {
				return ConnectorRequests.readAccess(mvc, sender.sessionJwt(), key);
			}

		},

		WORKFLOW("workflow-not-found") {

			@Override
			MvcTestResult share(MockMvcTester mvc, LoggedInUser sender, String key, String body) {
				return WorkflowRequests.share(mvc, sender.sessionJwt(), key, body);
			}

			@Override
			MvcTestResult readAccess(MockMvcTester mvc, LoggedInUser sender, String key) {
				return WorkflowRequests.readAccess(mvc, sender.sessionJwt(), key);
			}

		};

		private final String notFound;

		Kind(String notFound) {
			this.notFound = notFound;
		}

		abstract MvcTestResult share(MockMvcTester mvc, LoggedInUser sender, String key, String body);

		abstract MvcTestResult readAccess(MockMvcTester mvc, LoggedInUser sender, String key);

	}

	private record Resource(Kind kind, LoggedInUser owner, String key) {

	}

}
