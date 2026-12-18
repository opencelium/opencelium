package io.opencelium.core.user.directory;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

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
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The short user list of the share screens: each OpenCelium user with a session JWT reads the user ID, the username
 * and the icon fingerprint of each OpenCelium user of its tenant, also of a locked OpenCelium user and of an OpenCelium
 * user without a password, and nothing else of them: no email, no roles and no lock state. An OpenCelium user without
 * a role reads it too, and a request without a token gets 401. An OpenCelium user of another tenant in the same
 * database is not in the list.
 * <p>
 * The list is a JSON array without pages, as the other lists of the REST API, and its order is not part of the
 * contract. Each item has the fields {@code id}, {@code username} and {@code icon}, the names that the read of the
 * current OpenCelium user gives to the same data; {@code icon} is {@code null} for an OpenCelium user without an icon.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user and without an icon, and stores its own
 * OpenCelium users. An OpenCelium user of another tenant is written with the plain template: in the self-host mode the
 * tenant runner runs no other tenant.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class ShortUserListIntegrationTest {

	private static final String PATH = "/api/users/short-list";

	private static final String ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String OTHER_TENANT = "tenant-a";

	private static final String ICONS = "icons";

	private static final String ID = "id";

	private static final String USERNAME = "username";

	private static final String ICON = "icon";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final TypeReference<List<Map<String, Object>>> ITEMS = new TypeReference<>() {
	};

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ShortUserListIntegrationTest.class, () -> dataDir);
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
		mongo.remove(new Query(where(USERNAME).ne(ADMIN)), UserDocument.class);
		mongo.getCollection(ICONS).deleteMany(new Document());
	}

	@Test
	void shortListGivesEachUserOfTheTenantWithItsUserIdAndUsernameWhenAUserWithASessionJwtAsks() {
		LoggedInUser anna = logInANewUser("anna", null, Roles.MEMBER);
		UserDocument bob = UserFixture.aUser("bob", newPassword())
			.withEmail("bob@example.com")
			.withRoles(Roles.MEMBER)
			.locked()
			.storeIn(tenantRunner, documents);
		UserDocument carol = UserFixture.aUserWithoutPassword("carol")
			.withRoles(Roles.MEMBER)
			.storeIn(tenantRunner, documents);

		List<Map<String, Object>> items = itemsOf(shortList(anna.sessionJwt()));

		assertThat(items).as("the short user list")
			.containsExactlyInAnyOrder(item(adminId(), ADMIN, null), item(anna.userId(), "anna", null),
					item(bob.id(), "bob", null), item(carol.id(), "carol", null));
	}

	@Test
	void shortListGivesTheFingerprintOfTheIconWhenTheUserHasAnIcon() {
		LoggedInUser anna = logInANewUser("anna", null, Roles.MEMBER);
		LoggedInUser bob = logInANewUser("bob", null, Roles.MEMBER);
		String fingerprint = IconRequests.setMyIcon(mvc, anna.sessionJwt(), ImageFiles.png(64, 64));

		List<Map<String, Object>> items = itemsOf(shortList(bob.sessionJwt()));

		assertThat(items).as("the short user list")
			.containsExactlyInAnyOrder(item(adminId(), ADMIN, null), item(anna.userId(), "anna", fingerprint),
					item(bob.userId(), "bob", null));
	}

	@Test
	void shortListGivesNoEmailNoRolesAndNoLockStateWhenTheUsersHaveThem() {
		LoggedInUser anna = logInANewUser("anna", "anna@example.com", Roles.ADMIN, Roles.MEMBER);
		UserFixture.aUser("bob", newPassword())
			.withEmail("bob@example.com")
			.withRoles(Roles.MEMBER)
			.locked()
			.storeIn(tenantRunner, documents);

		MvcTestResult list = shortList(anna.sessionJwt());

		assertThat(itemsOf(list)).as("the items of the short user list")
			.hasSize(3)
			.allSatisfy(item -> assertThat(item.keySet()).as("the fields of an item")
				.containsExactlyInAnyOrder(ID, USERNAME, ICON));
		assertThat(list).bodyText().as("the body of the short user list").doesNotContain("@example.com");
	}

	@Test
	void shortListGivesTheListWhenTheUserHasNoRole() {
		LoggedInUser dave = logInANewUser("dave", null);

		List<Map<String, Object>> items = itemsOf(shortList(dave.sessionJwt()));

		assertThat(items).as("the short user list")
			.containsExactlyInAnyOrder(item(adminId(), ADMIN, null), item(dave.userId(), "dave", null));
	}

	@Test
	void shortListLeavesOutTheUserWhenItIsOfAnotherTenant() {
		LoggedInUser anna = logInANewUser("anna", null, Roles.MEMBER);
		UserDocument erin = mongo.insert(new UserDocument(null, OTHER_TENANT, "erin", null, null,
				Set.of(Roles.MEMBER), false, Instant.now()));
		assertThat(erin.id()).as("the ID of the OpenCelium user of the other tenant").isNotNull();

		List<Map<String, Object>> items = itemsOf(shortList(anna.sessionJwt()));

		assertThat(items).as("the user IDs of the short user list")
			.extracting(item -> item.get(ID))
			.doesNotContain(erin.id())
			.containsExactlyInAnyOrder(adminId(), anna.userId());
		assertThat(items).as("the usernames of the short user list")
			.extracting(item -> item.get(USERNAME))
			.doesNotContain("erin");
	}

	@Test
	void shortListGivesStatus401WithoutABodyWhenTheRequestHasNoToken() {
		MvcTestResult list = mvc.get().uri(PATH).exchange();

		assertThat(list).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(list).bodyText().isEmpty();
	}

	/** A read of the short user list, with the session JWT as the bearer token. */
	private MvcTestResult shortList(String sessionJwt) {
		return mvc.get().uri(PATH).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * Stores a new OpenCelium user of the self-host tenant with a password that no other case uses, and logs it in with
	 * the local login.
	 *
	 * @param email the email, or {@code null} for an OpenCelium user without one
	 * @param roles the roles; none for an OpenCelium user without a role
	 */
	private LoggedInUser logInANewUser(String username, String email, String... roles) {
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
	private String adminId() {
		UserDocument admin = mongo.findOne(new Query(where(USERNAME).is(ADMIN)
			.and(TenantDocument.TENANT_ID)
			.is(TenantId.SELF_HOST.value())), UserDocument.class);
		assertThat(admin).as("the default admin").isNotNull();
		return admin.id();
	}

	/** The items of a successful read of the short user list, which is a JSON array. */
	private static List<Map<String, Object>> itemsOf(MvcTestResult list) {
		assertThat(list).as("the read of the short user list").hasStatusOk();
		assertThat(list).bodyJson().as("the short user list").extractingPath("$").asArray();
		return JSON.readValue(LoginRequests.bodyOf(list), ITEMS);
	}

	/** An item of the short user list; the icon is {@code null} for an OpenCelium user without an icon. */
	private static Map<String, Object> item(String id, String username, String icon) {
		Map<String, Object> item = new HashMap<>();
		item.put(ID, id);
		item.put(USERNAME, username);
		item.put(ICON, icon);
		return item;
	}

	private static String newPassword() {
		return UUID.randomUUID().toString();
	}

}
