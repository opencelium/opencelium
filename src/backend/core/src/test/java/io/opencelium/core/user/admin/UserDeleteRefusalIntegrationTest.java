package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.ConnectorRequests;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.InvokerChanges;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The refused delete of an OpenCelium user. Core then changes nothing: the user documents, the session records, the
 * secrets, the icons, the invokers and the connectors of the tenant stay as they were before the request, so no
 * resource moves to another owner and no ACL entry changes.
 * <ul>
 * <li>A new owner that no OpenCelium user of the tenant is, also a text that is no user ID and the user ID of an
 * OpenCelium user of another tenant, gets the status code 400. The deleted OpenCelium user as its own new owner also
 * gets 400.</li>
 * <li>A tenant admin that deletes itself gets 400, by its user ID and by {@code me} in the path, and stays in the list
 * of the OpenCelium users.</li>
 * <li>An unknown user ID in the path, also a text that is no user ID and the user ID of an OpenCelium user of another
 * tenant, gets 404.</li>
 * <li>A sender that is no tenant admin gets 403 {@code access-denied}: a sender with the role {@code MEMBER} only, and
 * a sender whose stored user was locked or lost the role {@code ADMIN} after its login. In the self-host mode only a
 * sender with the role {@code ADMIN} passes the rule.</li>
 * </ul>
 * Each error response has the problem-details form with an error code. The endpoint chooses the error codes of its 400
 * and its 404, so the test examines only that the field is there.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, and stores and logs in its own OpenCelium users.
 * The OpenCelium user that a case tries to delete has a session, TOTP on, an icon, an invoker and a connector, each
 * resource with an ACL entry for the default admin, and an ACL entry on a connector of the default admin, so that each
 * collection of the delete holds data of it. The clock of
 * the application is the real clock, so the TOTP code of a confirmation is the code of the real time. The test reads
 * each collection of the delete with the plain template, and it writes an OpenCelium user of another tenant with it: in
 * the self-host mode the tenant runner runs no other tenant.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class UserDeleteRefusalIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String OTHER_TENANT = "tenant-a";

	/** The fields of the user document that a case reads or changes. */
	private static final String STORED_USERNAME = "username";

	private static final String STORED_ROLES = "roles";

	private static final String STORED_LOCKED = "locked";

	/** The collections that a delete changes, also through the move of the resources to the new owner. */
	private static final List<String> COLLECTIONS_OF_THE_DELETE = List.of("users", "sessions", "tenant_secrets",
			"icons", "invokers", "connectors");

	private static final String ACCESS_DENIED = "access-denied";

	/** The access level of the ACL entry of each resource of the OpenCelium user that a case tries to delete. */
	private static final String VIEW = "view";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UserDeleteRefusalIntegrationTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@BeforeEach
	void keepOnlyTheDefaultAdmin() {
		mongo.remove(new Query(where(STORED_USERNAME).ne(DEFAULT_ADMIN)), UserDocument.class);
	}

	@ParameterizedTest
	@ValueSource(strings = { "0123456789abcdef01234567", "not-a-user-id" })
	void deleteGivesStatus400AndChangesNothingWhenNoUserOfTheTenantHasTheIdOfTheNewOwner(String newOwnerId) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeUserWithData("ann");
		List<List<Document>> before = collectionsOfTheDelete();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id(), newOwnerId);

		assertProblemWithStatus(delete, HttpStatus.BAD_REQUEST);
		assertNothingChanged(before);
	}

	@Test
	void deleteGivesStatus400AndChangesNothingWhenTheNewOwnerIsTheDeletedUser() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeUserWithData("bob");
		List<List<Document>> before = collectionsOfTheDelete();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id(), user.id());

		assertProblemWithStatus(delete, HttpStatus.BAD_REQUEST);
		assertNothingChanged(before);
	}

	@Test
	void deleteGivesStatus400AndChangesNothingWhenTheNewOwnerIsAUserOfAnotherTenant() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeUserWithData("cal");
		UserDocument otherTenantUser = storeUserOfAnotherTenant("dan");
		List<List<Document>> before = collectionsOfTheDelete();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id(), otherTenantUser.id());

		assertProblemWithStatus(delete, HttpStatus.BAD_REQUEST);
		assertNothingChanged(before);
	}

	@Test
	void deleteGivesStatus400AndChangesNothingWhenAnAdminDeletesItselfByItsUserId() {
		LoggedInUser admin = logInANewAdmin();
		Account newOwner = storeUserWithData("eli");
		List<List<Document>> before = collectionsOfTheDelete();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), admin.userId(), newOwner.id());

		assertProblemWithStatus(delete, HttpStatus.BAD_REQUEST);
		assertNothingChanged(before);
	}

	@Test
	void deleteGivesStatus400AndKeepsTheAdminInTheUserListWhenAnAdminDeletesItselfAsMe() {
		LoggedInUser admin = logInANewAdmin();
		storeUserWithData("fay");
		List<List<Document>> before = collectionsOfTheDelete();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), UserRequests.ME);

		assertProblemWithStatus(delete, HttpStatus.BAD_REQUEST);
		assertNothingChanged(before);
		assertThat(UserRequests.itemsOf(UserRequests.list(mvc, admin.sessionJwt())))
			.as("the list of the OpenCelium users after the refusal")
			.anySatisfy(item -> assertThat(item).containsEntry(UserRequests.ID, admin.userId()));
	}

	@ParameterizedTest
	@ValueSource(strings = { "0123456789abcdef01234567", "not-a-user-id" })
	void deleteGivesStatus404AndChangesNothingWhenNoUserOfTheTenantHasTheId(String userId) {
		LoggedInUser admin = logInANewAdmin();
		storeUserWithData("gus");
		List<List<Document>> before = collectionsOfTheDelete();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), userId);

		assertProblemWithStatus(delete, HttpStatus.NOT_FOUND);
		assertNothingChanged(before);
	}

	@Test
	void deleteGivesStatus404AndChangesNothingWhenTheUserIsOfAnotherTenant() {
		LoggedInUser admin = logInANewAdmin();
		UserDocument otherTenantUser = storeUserOfAnotherTenant("hal");
		List<List<Document>> before = collectionsOfTheDelete();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), otherTenantUser.id());

		assertProblemWithStatus(delete, HttpStatus.NOT_FOUND);
		assertNothingChanged(before);
	}

	@Test
	void deleteGivesStatus403AccessDeniedAndChangesNothingWhenTheSenderHasTheRoleMemberOnly() {
		LoggedInUser member = logIn(storeAccount("ida", Roles.MEMBER));
		Account user = storeUserWithData("jem");
		List<List<Document>> before = collectionsOfTheDelete();

		MvcTestResult delete = UserRequests.delete(mvc, member.sessionJwt(), user.id());

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertNothingChanged(before);
	}

	@Test
	void deleteGivesStatus403AccessDeniedAndChangesNothingWhenTheStoredSenderIsLockedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeUserWithData("kai");
		changeStoredUser(admin, new Update().set(STORED_LOCKED, true));
		List<List<Document>> before = collectionsOfTheDelete();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertNothingChanged(before);
	}

	@Test
	void deleteGivesStatus403AccessDeniedAndChangesNothingWhenTheStoredSenderLostTheRoleAdminAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeUserWithData("lou");
		changeStoredUser(admin, new Update().set(STORED_ROLES, List.of(Roles.MEMBER)));
		List<List<Document>> before = collectionsOfTheDelete();

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertNothingChanged(before);
	}

	/**
	 * The response is an error in the problem-details form with the status code in the status line and in the body, and
	 * with an error code in the field {@code code}.
	 */
	private static void assertProblemWithStatus(MvcTestResult response, HttpStatus status) {
		assertThat(response).hasStatus(status).hasContentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON);
		assertThat(response).bodyJson().extractingPath("$.status").isEqualTo(status.value());
		assertThat(response).bodyJson().hasPath("$.code");
	}

	/** Each collection of the delete holds the same documents as before the request. */
	private void assertNothingChanged(List<List<Document>> before) {
		List<List<Document>> after = collectionsOfTheDelete();
		for (int i = 0; i < COLLECTIONS_OF_THE_DELETE.size(); i++) {
			assertThat(after.get(i)).as("the documents of the collection %s", COLLECTIONS_OF_THE_DELETE.get(i))
				.containsExactlyInAnyOrderElementsOf(before.get(i));
		}
	}

	/** The documents of each collection of the delete, in the order of {@link #COLLECTIONS_OF_THE_DELETE}. */
	private List<List<Document>> collectionsOfTheDelete() {
		return COLLECTIONS_OF_THE_DELETE.stream()
			.map(collection -> mongo.getCollection(collection).find().into(new ArrayList<Document>()))
			.map(List::copyOf)
			.toList();
	}

	/** Changes the user document of the sender after its login, as a change of another admin leaves it. */
	private void changeStoredUser(LoggedInUser sender, Update update) {
		UpdateResult result = mongo.updateFirst(new Query(where("_id").is(sender.userId())), update,
				UserDocument.class);
		assertThat(result.getMatchedCount()).as("the changed user documents").isEqualTo(1);
	}

	/**
	 * Stores a local OpenCelium user with the role {@code MEMBER} and gives it data in each collection of the delete: a
	 * session of a login, an icon, an invoker and a connector of that invoker with the secret of its protected value,
	 * each resource with an ACL entry at {@value #VIEW} for the default admin, and TOTP on with the secrets of the TOTP
	 * secret and of the recovery codes. The default admin also makes a connector of that invoker, with a name that no
	 * other case uses, and gives the OpenCelium user an ACL entry at {@value #VIEW} on it, so that a resource of another
	 * owner holds an ACL entry for the OpenCelium user. Each value of a protected item comes from a generator.
	 */
	private Account storeUserWithData(String prefix) {
		Account account = storeAccount(prefix, Roles.MEMBER);
		LoggedInUser owner = logIn(account);
		IconRequests.setMyIcon(mvc, owner.sessionJwt(), ImageFiles.png(32, 32));
		String invokerKey = InvokerChanges.upload(mvc, owner, "connector-desk.xml", InvokerFiles.connectorExample());
		assertThat(InvokerRequests.share(mvc, owner.sessionJwt(), invokerKey,
				InvokerRequests.shareBody(DEFAULT_ADMIN, VIEW)))
			.as("the share of the invoker with the default admin")
			.hasStatusOk();
		String connectorKey = makeConnector(owner.sessionJwt(), "Desk Prod", invokerKey);
		assertThat(ConnectorRequests.share(mvc, owner.sessionJwt(), connectorKey,
				InvokerRequests.shareBody(DEFAULT_ADMIN, VIEW)))
			.as("the share of the connector with the default admin")
			.hasStatusOk();
		String defaultAdmin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String adminConnectorKey = makeConnector(defaultAdmin, newName("Admin Desk "), invokerKey);
		assertThat(ConnectorRequests.share(mvc, defaultAdmin, adminConnectorKey,
				InvokerRequests.shareBody(account.username(), VIEW)))
			.as("the share of the connector of the default admin with the user")
			.hasStatusOk();
		LoginRequests.turnOnTotp(mvc, owner.sessionJwt(), Instant.now());
		return account;
	}

	/**
	 * Makes a connector of the invoker with the name and a value of {@code apiKey} from a generator, with the session JWT
	 * of the sender, and gives its connector key.
	 */
	private String makeConnector(String sessionJwt, String name, String invokerKey) {
		return ConnectorRequests.keyOf(ConnectorRequests.make(mvc, sessionJwt,
				ConnectorRequests.body(name, invokerKey, Map.of("apiKey", "Key-" + UUID.randomUUID())).toString()));
	}

	/** Writes an OpenCelium user of another tenant with the plain template. */
	private UserDocument storeUserOfAnotherTenant(String prefix) {
		return mongo.insert(new UserDocument(null, OTHER_TENANT, newName(prefix), null, null, Set.of(Roles.MEMBER),
				false, Instant.now()));
	}

	/** Stores a new OpenCelium user with the role {@code ADMIN} and logs it in with the local login. */
	private LoggedInUser logInANewAdmin() {
		return logIn(storeAccount("admin", Roles.ADMIN));
	}

	/** A successful local login of the OpenCelium user. */
	private LoggedInUser logIn(Account account) {
		MvcTestResult login = LoginRequests.logIn(mvc, account.username(), account.password());
		assertThat(login).as("the login of the user %s", account.id()).hasStatusOk();
		return new LoggedInUser(account.id(), LoginRequests.sessionJwtOf(login));
	}

	/**
	 * Stores a local OpenCelium user of the self-host tenant that is not locked, with the roles, and with a username and
	 * a password that no other case uses.
	 */
	private Account storeAccount(String prefix, String... roles) {
		String username = newName(prefix);
		String password = "Pw-" + UUID.randomUUID();
		UserDocument user = UserFixture.aUser(username, password).withRoles(roles).storeIn(tenantRunner, documents);
		return new Account(user.id(), username, password);
	}

	/** A username or a connector name that no other case uses, with the prefix. */
	private static String newName(String prefix) {
		return prefix + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

	/** A stored local OpenCelium user. */
	private record Account(String id, String username, String password) {

		@Override
		public String toString() {
			return "Account[id=" + id + "]";
		}

	}

}
