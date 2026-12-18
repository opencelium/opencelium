package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LdapRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OidcLoginRequests;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fake.FakeIdp;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * An admin cannot change the roles of a mapped OpenCelium user: {@code PATCH /api/users/{id}} with roles gets 409
 * {@code mapped-roles}, and the stored roles stay. A mapped OpenCelium user is an external OpenCelium user, without a
 * password, with a link to an LDAP configuration or an OIDC provider with role mapping; the OIDC providers of an OIDC
 * link are those with the issuer of the link. A change of the email or of the lock state of a mapped OpenCelium user
 * stays possible, also with roles in the body that are equal to the stored roles in any order: they are no change of
 * the roles. The roles of an OpenCelium user with a password, and of an external OpenCelium user whose link has no
 * role mapping, stay open to a change.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user and no session. The LDAP configuration of a new
 * fake LDAP directory and the OIDC provider {@code kc} of the fake IdP have role mapping: each maps 1 group to
 * {@code ADMIN} and 1 group to {@code MEMBER}. The default admin sends each change.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class MappedRolesChangeIntegrationTest {

	private static final String ISSUER_URL = "https://idp.example.com/realms/oc";

	private static final String CLIENT_ID = "core";

	private static final String PROVIDER_ID = "kc";

	private static final String ADMINS_DN = "cn=admins," + FakeLdapDirectory.GROUPS_DN;

	private static final String STAFF_DN = "cn=staff," + FakeLdapDirectory.GROUPS_DN;

	private static final String MAPPED_ROLES = "mapped-roles";

	private static final FakeIdp IDP = new FakeIdp();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, MappedRolesChangeIntegrationTest.class, () -> dataDir);
	}

	@TestBean(name = FakeIdp.BEAN_NAME, methodName = "fakeIdp")
	ClientHttpRequestFactory oidcRequestFactory;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final String clientSecret = UUID.randomUUID().toString();

	private final String bindPassword = newSecret();

	private FakeLdapDirectory directory;

	static ClientHttpRequestFactory fakeIdp() {
		return IDP;
	}

	@BeforeEach
	void saveTheLdapConfigurationAndTheOidcProviderWithRoleMappingWithoutASessionOrAnotherUser() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.getCollection("oidc_logins").deleteMany(new Document());
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), UserDocument.class);
		directory = new FakeLdapDirectory(LdapRequests.BIND_DN, bindPassword);
		LdapRequests.save(mvc, ldapConfiguration(true));
		IDP.reset();
		IDP.serveDiscoveryDocument(ISSUER_URL);
		IDP.registerClient(CLIENT_ID, clientSecret);
		Map<String, Object> provider = OidcLoginRequests.provider(PROVIDER_ID, ISSUER_URL, CLIENT_ID, clientSecret);
		provider.put("group-claim", "groups");
		provider.put("role-map", List.of(LdapRequests.roleMapItem("oc-admins", Roles.ADMIN),
				LdapRequests.roleMapItem("oc-staff", Roles.MEMBER)));
		OidcLoginRequests.saveProviderItems(mvc, List.of(provider));
		mongo.getCollection("sessions").deleteMany(new Document());
	}

	@AfterEach
	void stopTheLdapDirectory() {
		directory.close();
	}

	@Test
	void changeGivesStatus409MappedRolesAndKeepsTheRolesWhenAnAdminChangesTheRolesOfAMappedLdapUser() {
		String userId = newMappedLdapUser("staff");

		MvcTestResult change = change(userId, Map.of(UserRequests.ROLES, List.of(Roles.ADMIN, Roles.MEMBER)));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, MAPPED_ROLES);
		assertThat(stored(userId).roles()).as("the stored roles").containsExactly(Roles.MEMBER);
	}

	/** Roles equal to the stored roles are no change of the roles, also in another order. */
	@Test
	void changeChangesTheEmailWhenTheBodyHasTheStoredRolesOfTheMappedOpenCeliumUserInEachOrder() {
		String userId = newMappedLdapUser("admins", "staff");
		assertThat(stored(userId).roles()).as("the stored roles of the first LDAP login")
			.containsExactlyInAnyOrder(Roles.ADMIN, Roles.MEMBER);

		for (List<String> roles : List.of(List.of(Roles.ADMIN, Roles.MEMBER), List.of(Roles.MEMBER, Roles.ADMIN))) {
			String email = newName("new") + "@example.com";

			MvcTestResult change = change(userId, Map.of(UserRequests.ROLES, roles, UserRequests.EMAIL, email));

			assertThat(change).as("the change with the roles " + roles).hasStatusOk();
			assertThat(stored(userId).email()).as("the stored email").isEqualTo(email);
			assertThat(stored(userId).roles()).as("the stored roles")
				.containsExactlyInAnyOrder(Roles.ADMIN, Roles.MEMBER);
		}
	}

	@Test
	void changeGivesStatus409MappedRolesAndKeepsTheRolesWhenAnAdminChangesTheRolesOfAMappedOidcUser() {
		String userId = UserFixture.aUserWithoutPassword(newName("oidc"))
			.withRoles(Roles.MEMBER)
			.withOidcLink(ISSUER_URL, UUID.randomUUID().toString())
			.storeIn(tenantRunner, documents)
			.id();

		MvcTestResult change = change(userId, Map.of(UserRequests.ROLES, List.of(Roles.ADMIN)));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, MAPPED_ROLES);
		assertThat(stored(userId).roles()).as("the stored roles").containsExactly(Roles.MEMBER);
	}

	@Test
	void changeChangesTheEmailWhenTheOpenCeliumUserIsMapped() {
		String userId = newMappedLdapUser("staff");
		String email = newName("new") + "@example.com";

		MvcTestResult change = change(userId, Map.of(UserRequests.EMAIL, email));

		assertThat(change).hasStatusOk();
		assertThat(stored(userId).email()).as("the stored email").isEqualTo(email);
		assertThat(stored(userId).roles()).as("the stored roles").containsExactly(Roles.MEMBER);
	}

	@Test
	void changeChangesTheLockStateWhenTheOpenCeliumUserIsMapped() {
		String userId = newMappedLdapUser("staff");

		MvcTestResult change = change(userId, Map.of(UserRequests.LOCKED, true));

		assertThat(change).hasStatusOk();
		assertThat(stored(userId).locked()).as("the stored lock state").isTrue();
		assertThat(stored(userId).roles()).as("the stored roles").containsExactly(Roles.MEMBER);
	}

	@Test
	void changeChangesTheRolesWhenTheLdapConfigurationOfTheLinkHasNoRoleMappingAnyMore() {
		String userId = newMappedLdapUser("staff");
		LdapRequests.save(mvc, ldapConfiguration(false));

		MvcTestResult change = change(userId, Map.of(UserRequests.ROLES, List.of(Roles.ADMIN, Roles.MEMBER)));

		assertThat(change).hasStatusOk();
		assertThat(stored(userId).roles()).as("the stored roles").containsExactlyInAnyOrder(Roles.ADMIN, Roles.MEMBER);
	}

	@Test
	void changeChangesTheRolesOfAnOpenCeliumUserWithAPasswordWhenItsOidcLinkHasRoleMapping() {
		String userId = UserFixture.aUser(newName("bob"), newSecret())
			.withRoles(Roles.MEMBER)
			.withOidcLink(ISSUER_URL, UUID.randomUUID().toString())
			.storeIn(tenantRunner, documents)
			.id();

		MvcTestResult change = change(userId, Map.of(UserRequests.ROLES, List.of(Roles.ADMIN, Roles.MEMBER)));

		assertThat(change).hasStatusOk();
		assertThat(stored(userId).roles()).as("the stored roles").containsExactlyInAnyOrder(Roles.ADMIN, Roles.MEMBER);
	}

	/**
	 * A new LDAP OpenCelium user of the LDAP configuration with role mapping, from a first LDAP login of an LDAP
	 * account in the groups; gives its user ID.
	 *
	 * @param groupCns the {@code cn} of each group of the LDAP account: {@code admins} gives {@code ADMIN}, and
	 *                 {@code staff} gives {@code MEMBER}
	 */
	private String newMappedLdapUser(String... groupCns) {
		String username = newName("ldap");
		String password = newSecret();
		String dn = directory.addAccount(username, username + "@example.com", password);
		for (String groupCn : groupCns) {
			directory.addGroup(groupCn, dn);
		}
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the first LDAP login of %s", username).hasStatusOk();
		MvcTestResult me = LoginRequests.me(mvc, LoginRequests.sessionJwtOf(login));
		assertThat(me).as("the read of the current OpenCelium user").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(me), "$.id");
	}

	/**
	 * The LDAP configuration of the fake LDAP directory; with role mapping, it maps {@code cn=admins} to {@code ADMIN}
	 * and {@code cn=staff} to {@code MEMBER}.
	 */
	private Map<String, Object> ldapConfiguration(boolean roleMapping) {
		Map<String, Object> configuration = LdapRequests.directory(directory, bindPassword);
		return roleMapping ? LdapRequests.withRoleMapping(configuration, LdapRequests.roleMapItem(ADMINS_DN, Roles.ADMIN),
				LdapRequests.roleMapItem(STAFF_DN, Roles.MEMBER)) : configuration;
	}

	/** A change of the OpenCelium user by the default admin. */
	private MvcTestResult change(String userId, Map<String, ?> fields) {
		return UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), userId,
				UserRequests.jsonBody(fields));
	}

	private UserDocument stored(String userId) {
		UserDocument stored = mongo.findById(userId, UserDocument.class);
		assertThat(stored).as("the stored OpenCelium user").isNotNull();
		return stored;
	}

	/** A new random name with the prefix. */
	private static String newName(String prefix) {
		return prefix + "-" + UUID.randomUUID().toString().substring(0, 13);
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newSecret() {
		return UUID.randomUUID().toString();
	}

}
