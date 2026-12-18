package io.opencelium.core.user.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.testsupport.LdapRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OidcLoginRequests;
import io.opencelium.core.testsupport.fake.FakeIdp;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The role mapping of a login is the role mapping of the LDAP configuration or of the OIDC provider of that login. A
 * login without role mapping keeps the roles of the OpenCelium user, also when another LDAP configuration has role
 * mapping: a new external OpenCelium user gets {@code MEMBER}, and a later login keeps the stored roles. When an
 * installation admin removes the role mapping, the next login keeps the roles of the last login.
 * <p>
 * The last admin rule also applies to role mapping: when a login with role mapping would remove {@code ADMIN} from the
 * last unlocked admin of the tenant, that admin keeps {@code ADMIN}, in the database and in the session JWT, and core
 * writes 1 warning line with the user ID to the application log.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, an unlocked admin, and 2 fake LDAP directories
 * with the same base DN. The LDAP configuration {@code corp-a} has role mapping, which maps the group
 * {@code cn=admins} to {@code ADMIN} and the group {@code cn=staff} to {@code MEMBER}; the LDAP configuration
 * {@code corp-b} has none. The OIDC provider {@code kc} of the fake IdP has no role mapping. The case has no session of
 * the saves. The tests read the roles of a session JWT with {@code GET /api/auth/me}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LoginRolesIntegrationTest {

	private static final String ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String ISSUER_URL = "https://idp.example.com/realms/oc";

	private static final String CLIENT_ID = "core";

	private static final String PROVIDER_ID = "kc";

	private static final String ADMINS_DN = "cn=admins," + FakeLdapDirectory.GROUPS_DN;

	private static final String STAFF_DN = "cn=staff," + FakeLdapDirectory.GROUPS_DN;

	private static final FakeIdp IDP = new FakeIdp();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LoginRolesIntegrationTest.class, () -> dataDir);
	}

	@TestBean(name = FakeIdp.BEAN_NAME, methodName = "fakeIdp")
	ClientHttpRequestFactory oidcRequestFactory;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final String clientSecret = UUID.randomUUID().toString();

	private final String bindPasswordA = newSecret();

	private final String bindPasswordB = newSecret();

	/** The LDAP directory of the LDAP configuration with role mapping. */
	private FakeLdapDirectory directoryA;

	/** The LDAP directory of the LDAP configuration without role mapping. */
	private FakeLdapDirectory directoryB;

	static ClientHttpRequestFactory fakeIdp() {
		return IDP;
	}

	@BeforeEach
	void saveTheLdapConfigurationsAndTheOidcProviderWithoutASessionOrAnotherUser() {
		mongo.updateFirst(new Query(where(UserDocument.USERNAME).is(ADMIN)),
				new Update().set(UserDocument.ROLES, List.of(Roles.ADMIN)).set(UserDocument.LOCKED, false),
				UserDocument.class);
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.getCollection("oidc_logins").deleteMany(new Document());
		mongo.remove(new Query(where(UserDocument.USERNAME).ne(ADMIN)), UserDocument.class);
		directoryA = new FakeLdapDirectory(LdapRequests.BIND_DN, bindPasswordA);
		directoryB = new FakeLdapDirectory(LdapRequests.BIND_DN, bindPasswordB);
		LdapRequests.save(mvc, configurationA(true), configurationB());
		IDP.reset();
		IDP.serveDiscoveryDocument(ISSUER_URL);
		IDP.registerClient(CLIENT_ID, clientSecret);
		OidcLoginRequests.saveProviders(mvc, CLIENT_ID, clientSecret, Map.of(PROVIDER_ID, ISSUER_URL));
		mongo.getCollection("sessions").deleteMany(new Document());
	}

	@AfterEach
	void stopTheLdapDirectoriesAndKeepTheDefaultAdminAnAdmin() {
		directoryA.close();
		directoryB.close();
		mongo.updateFirst(new Query(where(UserDocument.USERNAME).is(ADMIN)),
				new Update().set(UserDocument.ROLES, List.of(Roles.ADMIN)).set(UserDocument.LOCKED, false),
				UserDocument.class);
	}

	/**
	 * The LDAP account of {@code corp-b} is in a group of its LDAP directory with the DN of the group that the role
	 * map of {@code corp-a} maps to {@code ADMIN}; the role map of another LDAP configuration does not apply.
	 */
	@Test
	void loginGivesMemberAndThenKeepsTheStoredRolesWhenTheLdapConfigurationOfTheLoginHasNoRoleMapping() {
		String username = newUsername();
		String password = newSecret();
		directoryB.addGroup("admins", directoryB.addAccount(username, username + "@example.com", password));

		MvcTestResult first = LoginRequests.me(mvc, ldapLogin(username, password));
		String userId = userIdOf(first);
		setStoredRoles(userId, Set.of(Roles.ADMIN));
		MvcTestResult second = LoginRequests.me(mvc, ldapLogin(username, password));

		assertThat(sessionRolesOf(first)).as("the roles of the session JWT of the first login")
			.containsExactly(Roles.MEMBER);
		assertThat(sessionRolesOf(second)).as("the roles of the session JWT of the second login")
			.containsExactly(Roles.ADMIN);
		assertThat(storedRoles(userId)).as("the stored roles").containsExactly(Roles.ADMIN);
	}

	@Test
	void callbackGivesMemberAndThenKeepsTheStoredRolesWhenTheOidcProviderHasNoRoleMapping() {
		String subject = UUID.randomUUID().toString();
		Map<String, Object> claims = Map.of("groups", List.of(ADMINS_DN, "admins"));

		MvcTestResult first = LoginRequests.me(mvc,
				OidcLoginRequests.logInAndExchange(mvc, IDP, PROVIDER_ID, subject, claims));
		String userId = userIdOf(first);
		setStoredRoles(userId, Set.of(Roles.ADMIN));
		MvcTestResult second = LoginRequests.me(mvc,
				OidcLoginRequests.logInAndExchange(mvc, IDP, PROVIDER_ID, subject, claims));

		assertThat(sessionRolesOf(first)).as("the roles of the session JWT of the first login")
			.containsExactly(Roles.MEMBER);
		assertThat(sessionRolesOf(second)).as("the roles of the session JWT of the second login")
			.containsExactly(Roles.ADMIN);
		assertThat(storedRoles(userId)).as("the stored roles").containsExactly(Roles.ADMIN);
	}

	@Test
	void loginKeepsTheRolesOfTheLastLoginWhenAnInstallationAdminRemovesTheRoleMapping() {
		String username = newUsername();
		String password = newSecret();
		String dn = directoryA.addAccount(username, username + "@example.com", password);
		directoryA.addGroup("staff", dn);
		String userId = userIdOf(LoginRequests.me(mvc, ldapLogin(username, password)));
		assertThat(storedRoles(userId)).as("the stored roles of the login with role mapping")
			.containsExactly(Roles.MEMBER);
		directoryA.addGroup("admins", dn);
		LdapRequests.save(mvc, configurationA(false), configurationB());

		MvcTestResult me = LoginRequests.me(mvc, ldapLogin(username, password));

		assertThat(userIdOf(me)).as("the OpenCelium user of the login without role mapping").isEqualTo(userId);
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly(Roles.MEMBER);
		assertThat(storedRoles(userId)).as("the stored roles").containsExactly(Roles.MEMBER);
	}

	/**
	 * An admin gave {@code ADMIN} to the mapped OpenCelium user before the role mapping, and the default admin lost
	 * {@code ADMIN}: the mapped OpenCelium user is the last unlocked admin, and its groups give only {@code MEMBER}.
	 */
	@Test
	void loginKeepsAdminAndWritesOneWarningWithTheUserIdWhenRoleMappingRemovesAdminFromTheLastAdmin(
			CapturedOutput output) {
		String username = newUsername();
		String password = newSecret();
		directoryA.addGroup("staff", directoryA.addAccount(username, username + "@example.com", password));
		String userId = userIdOf(LoginRequests.me(mvc, ldapLogin(username, password)));
		setStoredRoles(userId, Set.of(Roles.ADMIN));
		mongo.updateFirst(new Query(where(UserDocument.USERNAME).is(ADMIN)),
				new Update().set(UserDocument.ROLES, List.of(Roles.MEMBER)), UserDocument.class);
		int start = output.getAll().length();

		MvcTestResult me = LoginRequests.me(mvc, ldapLogin(username, password));

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").contains(Roles.ADMIN);
		assertThat(storedRoles(userId)).as("the stored roles").contains(Roles.ADMIN);
		assertThat(output.getAll().substring(start).lines().filter(line -> line.contains(" WARN ")))
			.as("the warning lines of the login")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(userId));
	}

	/**
	 * The LDAP configuration {@code corp-a} of the fake LDAP directory A; with role mapping, it maps {@code cn=admins}
	 * to {@code ADMIN} and {@code cn=staff} to {@code MEMBER}.
	 */
	private Map<String, Object> configurationA(boolean roleMapping) {
		Map<String, Object> configuration = LdapRequests.directory(directoryA, bindPasswordA);
		configuration.put("id", "corp-a");
		return roleMapping ? LdapRequests.withRoleMapping(configuration, LdapRequests.roleMapItem(ADMINS_DN, "ADMIN"),
				LdapRequests.roleMapItem(STAFF_DN, "MEMBER")) : configuration;
	}

	/** The LDAP configuration {@code corp-b} of the fake LDAP directory B, without role mapping. */
	private Map<String, Object> configurationB() {
		Map<String, Object> configuration = LdapRequests.directory(directoryB, bindPasswordB);
		configuration.put("id", "corp-b");
		return configuration;
	}

	/** An LDAP login on the login endpoint, which must succeed; gives its session JWT. */
	private String ldapLogin(String username, String password) {
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the LDAP login of %s", username).hasStatusOk();
		return LoginRequests.sessionJwtOf(login);
	}

	/** Replaces the stored roles of the OpenCelium user, as an older login or an admin left them. */
	private void setStoredRoles(String userId, Set<String> roles) {
		mongo.updateFirst(new Query(where(UserDocument.ID).is(userId)),
				new Update().set(UserDocument.ROLES, List.copyOf(roles)), UserDocument.class);
	}

	private List<String> storedRoles(String userId) {
		UserDocument stored = mongo.findById(userId, UserDocument.class);
		assertThat(stored).as("the stored OpenCelium user").isNotNull();
		return List.copyOf(stored.roles());
	}

	/** The field {@code roles} of the response of {@code GET /api/auth/me}: the roles of the session JWT. */
	private static List<String> sessionRolesOf(MvcTestResult me) {
		assertThat(me).as("the read of the current OpenCelium user").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(me), "$.roles");
	}

	/** The field {@code id} of the response of {@code GET /api/auth/me}: the user ID of the session JWT. */
	private static String userIdOf(MvcTestResult me) {
		assertThat(me).as("the read of the current OpenCelium user").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(me), "$.id");
	}

	private static String newUsername() {
		return "ldap-" + UUID.randomUUID().toString().substring(0, 13);
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newSecret() {
		return UUID.randomUUID().toString();
	}

}
