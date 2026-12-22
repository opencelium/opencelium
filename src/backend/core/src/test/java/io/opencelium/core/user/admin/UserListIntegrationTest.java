package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
import org.bson.Document;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocument;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.TotpState;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.UserRequests.EMAIL;
import static io.opencelium.core.testsupport.UserRequests.ICON;
import static io.opencelium.core.testsupport.UserRequests.ID;
import static io.opencelium.core.testsupport.UserRequests.LDAP;
import static io.opencelium.core.testsupport.UserRequests.LOCAL;
import static io.opencelium.core.testsupport.UserRequests.LOCKED;
import static io.opencelium.core.testsupport.UserRequests.LOGIN_STRATEGY;
import static io.opencelium.core.testsupport.UserRequests.OIDC;
import static io.opencelium.core.testsupport.UserRequests.ROLES;
import static io.opencelium.core.testsupport.UserRequests.TOTP_ON;
import static io.opencelium.core.testsupport.UserRequests.USERNAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.util.Throwables.getStackTrace;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The list of the OpenCelium users for an admin: an admin of the tenant reads the user data of each OpenCelium user of
 * its tenant: the user ID, the username, the email, the roles, the lock state, the TOTP state, the login strategy and
 * the icon fingerprint, and no other field of a user, for example no password hash and no data of an OIDC link or an
 * LDAP link. An OpenCelium user of another tenant in the same database is not in the list.
 * <p>
 * The list needs the rule "tenant admin" with the stored sender: core reads the sender from the database for each
 * request. A sender without the role {@code ADMIN} gets 403 {@code access-denied}. So does a sender whose session JWT
 * still holds {@code ADMIN} when the stored user lost that role or was locked after the login. A sender that the
 * database does not hold any more gets 401 with the header {@code WWW-Authenticate} and no body, whatever roles its
 * session JWT holds. The TOTP state is {@code true} only for a confirmed TOTP setup.
 * <p>
 * The list is a JSON array without pages, as the other lists of the REST API, and its order is not part of the
 * contract. A field without a value, for example the email of an OpenCelium user without an email, is in the item with
 * {@code null}. Each case starts with the default admin as the only OpenCelium user and without an icon, and stores its
 * own OpenCelium users; a test changes a stored user through its user document, as a change of an admin leaves it.
 * <p>
 * A stored user that lacks a field stops the list with an error that holds no password hash, because the servlet
 * container writes the error with each cause to the log.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class UserListIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	/** The fields of the user document that a case reads or changes. */
	private static final String STORED_USERNAME = "username";

	private static final String STORED_ROLES = "roles";

	private static final String STORED_LOCKED = "locked";

	private static final String OTHER_TENANT = "tenant-a";

	private static final String ICONS = "icons";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String ISSUER = "https://idp.example.com/realms/oc";

	private static final String LDAP_DN = "uid=dave,ou=people,dc=example,dc=com";

	private static final PasswordEncoder PASSWORD_ENCODER = PasswordEncoderFactories.createDelegatingPasswordEncoder();

	private static final Set<String> USER_DATA = Set.of(ID, USERNAME, EMAIL, ROLES, LOCKED, TOTP_ON, LOGIN_STRATEGY,
			ICON);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UserListIntegrationTest.class, () -> dataDir);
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
	void keepOnlyTheDefaultAdminWithoutAnIcon() {
		mongo.remove(new Query(where(STORED_USERNAME).ne(DEFAULT_ADMIN)), UserDocument.class);
		mongo.getCollection(ICONS).deleteMany(new Document());
	}

	@Test
	void listGivesTheUserDataOfEachUserOfTheTenantWhenAnAdminAsks() {
		String adminUsername = newUsername("admin");
		LoggedInUser admin = logInANewUser(adminUsername, Roles.ADMIN);
		LoggedInUser anna = logInANewUserWithEmail("anna", "anna@example.com", Roles.MEMBER);
		String annaIcon = IconRequests.setMyIcon(mvc, anna.sessionJwt(), ImageFiles.png(64, 64));
		UserDocument bob = UserFixture.aUser("bob", newPassword()).locked().storeIn(tenantRunner, documents);
		UserDocument carol = UserFixture.aUserWithoutPassword("carol")
			.withEmail("carol@example.com")
			.withRoles(Roles.MEMBER)
			.withOidcLink(ISSUER, "subject-of-carol")
			.storeIn(tenantRunner, documents);
		UserDocument dave = store(new UserDocument(null, TenantId.SELF_HOST.value(), "dave", "dave@example.com", null,
				Set.of(Roles.MEMBER), false, Instant.now(), List.of(), null,
				new UserDocument.LdapLink("directory-1", LDAP_DN)));
		UserDocument erin = store(new UserDocument(null, TenantId.SELF_HOST.value(), "erin", null,
				PASSWORD_ENCODER.encode(newPassword()), Set.of(Roles.ADMIN, Roles.MEMBER), false, Instant.now(),
				List.of(), new UserDocument.Totp(TotpState.ON,
						new SecretReference(TenantId.SELF_HOST, "totp-secret-of-erin"), List.of(), 0L),
				null));
		String defaultAdminId = defaultAdminId();

		List<Map<String, Object>> items = UserRequests.itemsOf(UserRequests.list(mvc, admin.sessionJwt()));

		assertThat(items).as("the user IDs of the list")
			.extracting(item -> item.get(ID))
			.containsExactlyInAnyOrder(defaultAdminId, admin.userId(), anna.userId(), bob.id(), carol.id(), dave.id(),
					erin.id());
		assertUserData(itemOf(items, defaultAdminId), DEFAULT_ADMIN, null, Set.of(Roles.ADMIN), false, false, LOCAL,
				null);
		assertUserData(itemOf(items, admin.userId()), adminUsername, null, Set.of(Roles.ADMIN), false, false, LOCAL,
				null);
		assertUserData(itemOf(items, anna.userId()), "anna", "anna@example.com", Set.of(Roles.MEMBER), false, false,
				LOCAL, annaIcon);
		assertUserData(itemOf(items, bob.id()), "bob", null, Set.of(), true, false, LOCAL, null);
		assertUserData(itemOf(items, carol.id()), "carol", "carol@example.com", Set.of(Roles.MEMBER), false, false,
				OIDC, null);
		assertUserData(itemOf(items, dave.id()), "dave", "dave@example.com", Set.of(Roles.MEMBER), false, false, LDAP,
				null);
		assertUserData(itemOf(items, erin.id()), "erin", null, Set.of(Roles.ADMIN, Roles.MEMBER), false, true, LOCAL,
				null);
	}

	@Test
	void listGivesTheTotpStateFalseWhenTheUserHasATotpSetupThatItDidNotConfirm() {
		LoggedInUser admin = logInANewUser(newUsername("admin"), Roles.ADMIN);
		UserDocument fay = store(new UserDocument(null, TenantId.SELF_HOST.value(), "fay", null,
				PASSWORD_ENCODER.encode(newPassword()), Set.of(Roles.MEMBER), false, Instant.now(), List.of(),
				new UserDocument.Totp(TotpState.SETUP, new SecretReference(TenantId.SELF_HOST, "totp-secret-of-fay")),
				null));

		List<Map<String, Object>> items = UserRequests.itemsOf(UserRequests.list(mvc, admin.sessionJwt()));

		assertUserData(itemOf(items, fay.id()), "fay", null, Set.of(Roles.MEMBER), false, false, LOCAL, null);
	}

	@Test
	void listGivesOnlyTheFieldsOfTheUserDataWhenTheUsersHaveAPasswordHashAndLinks() {
		LoggedInUser admin = logInANewUser(newUsername("admin"), Roles.ADMIN);
		UserFixture.aUserWithoutPassword("carol")
			.withRoles(Roles.MEMBER)
			.withOidcLink(ISSUER, "subject-of-carol")
			.storeIn(tenantRunner, documents);
		store(new UserDocument(null, TenantId.SELF_HOST.value(), "dave", null, null, Set.of(Roles.MEMBER), false,
				Instant.now(), List.of(), null, new UserDocument.LdapLink("directory-1", LDAP_DN)));

		MvcTestResult list = UserRequests.list(mvc, admin.sessionJwt());

		assertThat(UserRequests.itemsOf(list)).as("the items of the list")
			.hasSize(4)
			.allSatisfy(item -> assertThat(item.keySet()).as("the fields of an item")
				.containsExactlyInAnyOrderElementsOf(USER_DATA));
		assertThat(list).bodyText()
			.as("the body of the list")
			.doesNotContain("{bcrypt}", "passwordHash", ISSUER, "subject-of-carol", LDAP_DN, "directory-1");
	}

	@Test
	void listLeavesOutTheUserWhenItIsOfAnotherTenant() {
		LoggedInUser admin = logInANewUser(newUsername("admin"), Roles.ADMIN);
		UserDocument frank = mongo.insert(new UserDocument(null, OTHER_TENANT, "frank", "frank@example.com", null,
				Set.of(Roles.ADMIN), false, Instant.now()));
		assertThat(frank.id()).as("the ID of the OpenCelium user of the other tenant").isNotNull();

		MvcTestResult list = UserRequests.list(mvc, admin.sessionJwt());

		assertThat(UserRequests.itemsOf(list)).as("the user IDs of the list")
			.extracting(item -> item.get(ID))
			.containsExactlyInAnyOrder(defaultAdminId(), admin.userId());
		assertThat(list).bodyText().as("the body of the list").doesNotContain(frank.id(), "frank");
	}

	@Test
	void listGivesStatus403AccessDeniedWhenTheSenderHasTheRoleMemberOnly() {
		LoggedInUser member = logInANewUser(newUsername("member"), Roles.MEMBER);

		LoginRequests.assertProblem(UserRequests.list(mvc, member.sessionJwt()), HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	@Test
	void listGivesStatus403AccessDeniedWhenTheSenderHasNoRole() {
		LoggedInUser withoutRole = logInANewUser(newUsername("norole"));

		LoginRequests.assertProblem(UserRequests.list(mvc, withoutRole.sessionJwt()), HttpStatus.FORBIDDEN,
				ACCESS_DENIED);
	}

	@Test
	void listGivesStatus403AccessDeniedWhenTheStoredSenderLostTheAdminRoleAfterItsLogin() {
		LoggedInUser admin = logInANewUser(newUsername("admin"), Roles.ADMIN);
		changeStoredUser(admin.userId(), new Update().set(STORED_ROLES, List.of(Roles.MEMBER)));
		assertSessionJwtHoldsTheAdminRole(admin);

		LoginRequests.assertProblem(UserRequests.list(mvc, admin.sessionJwt()), HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	@Test
	void listGivesStatus403AccessDeniedWhenTheStoredSenderIsLockedAfterItsLogin() {
		LoggedInUser admin = logInANewUser(newUsername("admin"), Roles.ADMIN);
		changeStoredUser(admin.userId(), new Update().set(STORED_LOCKED, true));
		assertSessionJwtHoldsTheAdminRole(admin);

		LoginRequests.assertProblem(UserRequests.list(mvc, admin.sessionJwt()), HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	@Test
	void listGivesStatus401WithoutABodyWhenTheSenderWasDeletedAfterItsLogin() {
		LoggedInUser admin = logInANewUser(newUsername("admin"), Roles.ADMIN);
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(admin.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult list = UserRequests.list(mvc, admin.sessionJwt());

		assertThat(list).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(list).bodyText().isEmpty();
	}

	@Test
	void listGivesStatus401WithoutABodyWhenTheSenderWithTheRoleMemberWasDeletedAfterItsLogin() {
		LoggedInUser member = logInANewUser(newUsername("member"), Roles.MEMBER);
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(member.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult list = UserRequests.list(mvc, member.sessionJwt());

		assertThat(list).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(list).bodyText().isEmpty();
	}

	@Test
	void listStopsWithoutThePasswordHashInTheErrorWhenAStoredUserLacksAField() {
		LoggedInUser admin = logInANewUser(newUsername("admin"), Roles.ADMIN);
		UserDocument damaged = UserFixture.aUser("greta", newPassword()).storeIn(tenantRunner, documents);
		changeStoredUser(damaged.id(), new Update().unset(STORED_LOCKED));

		MvcTestResult list = UserRequests.list(mvc, admin.sessionJwt());

		assertThat(list).hasFailed();
		assertThat(getStackTrace(list.getUnresolvedException())).as("the error with each cause")
			.contains("UserDocument")
			.doesNotContain(damaged.passwordHash());
	}

	/**
	 * The item has the user data of the OpenCelium user, with the user ID of the item.
	 *
	 * @param email the email, or {@code null} for an OpenCelium user without an email
	 * @param icon  the icon fingerprint, or {@code null} for an OpenCelium user without an icon
	 */
	private static void assertUserData(Map<String, Object> item, String username, String email, Set<String> roles,
			boolean locked, boolean totpOn, String loginStrategy, String icon) {
		assertThat(item).as("the user data of %s", username)
			.containsEntry(USERNAME, username)
			.containsEntry(EMAIL, email)
			.containsEntry(LOCKED, locked)
			.containsEntry(TOTP_ON, totpOn)
			.containsEntry(LOGIN_STRATEGY, loginStrategy)
			.containsEntry(ICON, icon);
		assertThat(item.get(ROLES)).as("the roles of %s", username)
			.asInstanceOf(InstanceOfAssertFactories.LIST)
			.containsExactlyInAnyOrderElementsOf(roles);
	}

	/** The item of the list with the user ID. */
	private static Map<String, Object> itemOf(List<Map<String, Object>> items, String userId) {
		return items.stream()
			.filter(item -> userId.equals(item.get(ID)))
			.findFirst()
			.orElseThrow(() -> new AssertionError("The list has no item with the user ID " + userId + "."));
	}

	/** The session JWT of the login still holds the role {@code ADMIN}: the read of the current user shows it. */
	private void assertSessionJwtHoldsTheAdminRole(LoggedInUser admin) {
		MvcTestResult me = LoginRequests.me(mvc, admin.sessionJwt());
		assertThat(me).as("the read of the current user").hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.roles").asArray().contains(Roles.ADMIN);
	}

	/** Changes the user document of the OpenCelium user, as a change of an admin leaves it. */
	private void changeStoredUser(String userId, Update update) {
		UpdateResult result = mongo.updateFirst(new Query(where("_id").is(userId)), update, UserDocument.class);
		assertThat(result.getMatchedCount()).as("the changed user documents").isEqualTo(1);
	}

	/** Stores the user document in the self-host tenant through the tenant-document access. */
	private UserDocument store(UserDocument user) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> documents.insert(user));
	}

	/**
	 * Stores a new OpenCelium user of the self-host tenant without an email and with a password that no other case
	 * uses, and logs it in with the local login.
	 *
	 * @param roles the roles; none for an OpenCelium user without a role
	 */
	private LoggedInUser logInANewUser(String username, String... roles) {
		return logInANewUserWithEmail(username, null, roles);
	}

	/**
	 * Stores a new OpenCelium user as {@link #logInANewUser(String, String...)} does, with the email.
	 *
	 * @param email the email, or {@code null} for an OpenCelium user without one
	 */
	private LoggedInUser logInANewUserWithEmail(String username, String email, String... roles) {
		String password = newPassword();
		UserDocument user = UserFixture.aUser(username, password)
			.withEmail(email)
			.withRoles(roles)
			.storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of %s", username).hasStatusOk();
		return new LoggedInUser(user.id(), LoginRequests.sessionJwtOf(login));
	}

	/** The user ID of the default admin of the self-host tenant, which core makes at the start of the database. */
	private String defaultAdminId() {
		UserDocument admin = mongo.findOne(new Query(where(STORED_USERNAME).is(DEFAULT_ADMIN)
			.and(TenantDocument.TENANT_ID)
			.is(TenantId.SELF_HOST.value())), UserDocument.class);
		assertThat(admin).as("the default admin").isNotNull();
		return admin.id();
	}

	/** A username that no other case uses, with the prefix. */
	private static String newUsername(String prefix) {
		return prefix + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

	private static String newPassword() {
		return "Pw-" + UUID.randomUUID();
	}

}
