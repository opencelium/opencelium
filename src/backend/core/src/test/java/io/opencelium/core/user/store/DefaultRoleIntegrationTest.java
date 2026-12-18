package io.opencelium.core.user.store;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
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
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LdapRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OidcLoginRequests;
import io.opencelium.core.testsupport.fake.FakeIdp;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.testsupport.fixture.UserFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * When an LDAP login or an OIDC login makes a new OpenCelium user, the OpenCelium user gets the role {@code MEMBER}:
 * the stored user holds it, and the session JWT of the login carries it. This also holds for an OIDC provider with the
 * email-link option on, when no OpenCelium user has the verified email of the ID token. A later login does not change
 * the roles: an OpenCelium user that an older login made without a role stays without a role, and an OpenCelium user
 * with the role {@code ADMIN} keeps it and gets no role {@code MEMBER}. An OIDC login that links an existing
 * OpenCelium user through the email-link option does not make the OpenCelium user, so that OpenCelium user keeps its
 * roles too.
 * <p>
 * The tests read the roles of a session JWT with {@code GET /api/auth/me}, which gives the roles of the session JWT.
 * A test gives a stored OpenCelium user other roles through a change of its user document, as an older login or an
 * admin left them. Each case starts with the default admin as the only OpenCelium user, a fake LDAP directory with the
 * LDAP account {@code jdoe} and its saved LDAP configuration, and the OIDC provider {@code kc} of the fake IdP without
 * the email-link option. The case has no session of the saves.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class DefaultRoleIntegrationTest {

	private static final String ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String ISSUER_URL = "https://idp.example.com/realms/oc";

	private static final String CLIENT_ID = "core";

	private static final String PROVIDER_ID = "kc";

	private static final FakeIdp IDP = new FakeIdp();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, DefaultRoleIntegrationTest.class, () -> dataDir);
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

	private final String jdoePassword = UUID.randomUUID().toString();

	private FakeLdapDirectory directory;

	static ClientHttpRequestFactory fakeIdp() {
		return IDP;
	}

	@BeforeEach
	void saveTheLdapDirectoryAndTheOidcProviderWithoutASessionOrAnotherUser() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.getCollection("oidc_logins").deleteMany(new Document());
		mongo.remove(new Query(where("username").ne(ADMIN)), UserDocument.class);
		String bindPassword = UUID.randomUUID().toString();
		directory = new FakeLdapDirectory(LdapRequests.BIND_DN, bindPassword);
		directory.addAccount("jdoe", "jdoe@example.com", jdoePassword);
		LdapRequests.save(mvc, LdapRequests.directory(directory, bindPassword));
		IDP.reset();
		IDP.serveDiscoveryDocument(ISSUER_URL);
		IDP.registerClient(CLIENT_ID, clientSecret);
		OidcLoginRequests.saveProviders(mvc, CLIENT_ID, clientSecret, Map.of(PROVIDER_ID, ISSUER_URL));
		mongo.getCollection("sessions").deleteMany(new Document());
	}

	@AfterEach
	void stopTheLdapDirectory() {
		directory.close();
	}

	@Test
	void loginGivesTheNewOpenCeliumUserTheMemberRoleWhenAnLdapAccountLogsInTheFirstTime() {
		String sessionJwt = ldapLogin();

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly(Roles.MEMBER);
		assertThat(storedRoles(userIdOf(me))).as("the stored roles").containsExactly(Roles.MEMBER);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rolesOfAnOlderLoginOrOfAnAdmin")
	void loginKeepsTheStoredRolesWhenTheLdapOpenCeliumUserLogsInAgain(String name, Set<String> roles) {
		String userId = userIdOf(LoginRequests.me(mvc, ldapLogin()));
		setStoredRoles(userId, roles);

		MvcTestResult me = LoginRequests.me(mvc, ldapLogin());

		assertThat(userIdOf(me)).as("the OpenCelium user of the second login").isEqualTo(userId);
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactlyInAnyOrderElementsOf(roles);
		assertThat(storedRoles(userId)).as("the stored roles").containsExactlyInAnyOrderElementsOf(roles);
	}

	@Test
	void callbackGivesTheNewOpenCeliumUserTheMemberRoleWhenAnOidcAccountLogsInTheFirstTime() {
		String sessionJwt = oidcLogin(newSubject(), Map.of());

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly(Roles.MEMBER);
		assertThat(storedRoles(userIdOf(me))).as("the stored roles").containsExactly(Roles.MEMBER);
	}

	@Test
	void callbackGivesTheNewOpenCeliumUserTheMemberRoleWhenTheEmailLinkOptionIsOnAndNoUserHasTheEmail() {
		turnOnTheEmailLinkOption();

		String sessionJwt = oidcLogin(newSubject(), verified("dave@example.com"));

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly(Roles.MEMBER);
		assertThat(storedRoles(userIdOf(me))).as("the stored roles").containsExactly(Roles.MEMBER);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rolesOfAnOlderLoginOrOfAnAdmin")
	void callbackKeepsTheStoredRolesWhenTheOidcOpenCeliumUserLogsInAgain(String name, Set<String> roles) {
		String subject = newSubject();
		String userId = userIdOf(LoginRequests.me(mvc, oidcLogin(subject, Map.of())));
		setStoredRoles(userId, roles);

		MvcTestResult me = LoginRequests.me(mvc, oidcLogin(subject, Map.of()));

		assertThat(userIdOf(me)).as("the OpenCelium user of the second login").isEqualTo(userId);
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactlyInAnyOrderElementsOf(roles);
		assertThat(storedRoles(userId)).as("the stored roles").containsExactlyInAnyOrderElementsOf(roles);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rolesOfAnOlderLoginOrOfAnAdmin")
	void callbackKeepsTheStoredRolesWhenTheEmailLinkOptionLinksTheOpenCeliumUserWithTheEmail(String name,
			Set<String> roles) {
		String bob = UserFixture.aUser("bob", UUID.randomUUID().toString())
			.withEmail("bob@example.com")
			.withRoles(roles.toArray(String[]::new))
			.storeIn(tenantRunner, documents)
			.id();
		turnOnTheEmailLinkOption();

		MvcTestResult me = LoginRequests.me(mvc, oidcLogin(newSubject(), verified("bob@example.com")));

		assertThat(userIdOf(me)).as("the OpenCelium user of the login").isEqualTo(bob);
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactlyInAnyOrderElementsOf(roles);
		assertThat(storedRoles(bob)).as("the stored roles").containsExactlyInAnyOrderElementsOf(roles);
	}

	/** The name of each case and the roles of a stored OpenCelium user before its login. */
	static Stream<Arguments> rolesOfAnOlderLoginOrOfAnAdmin() {
		return Stream.of(arguments("no role", Set.of()), arguments("the role ADMIN", Set.of(Roles.ADMIN)));
	}

	/** A login of the LDAP account {@code jdoe} on the login endpoint, which must succeed; gives its session JWT. */
	private String ldapLogin() {
		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);
		assertThat(login).as("the LDAP login of jdoe").hasStatusOk();
		return LoginRequests.sessionJwtOf(login);
	}

	/**
	 * A complete OIDC login of the person with the subject at {@value #PROVIDER_ID}, and the exchange of its login code;
	 * gives the session JWT of the exchange.
	 *
	 * @param claims the claims of the ID token in addition to its default claims
	 */
	private String oidcLogin(String subject, Map<String, ?> claims) {
		String loginVerifier = OidcLoginRequests.newLoginVerifier();
		String redirect = OidcLoginRequests.logInAtTheIdp(mvc, IDP, PROVIDER_ID, OidcLoginRequests.s256(loginVerifier),
				subject, claims);
		String loginCode = OidcLoginRequests.loginCodeOf(OidcLoginRequests.callback(mvc, redirect));
		MvcTestResult exchange = LoginRequests.exchange(mvc, loginCode, loginVerifier);
		assertThat(exchange).as("the exchange of the login code").hasStatusOk();
		return LoginRequests.sessionJwtOf(exchange);
	}

	/** Saves the OIDC provider again, with the email-link option on; the case has no session of the save. */
	private void turnOnTheEmailLinkOption() {
		OidcLoginRequests.saveProviders(mvc, CLIENT_ID, clientSecret, Map.of(PROVIDER_ID, ISSUER_URL),
				Set.of(PROVIDER_ID));
		mongo.getCollection("sessions").deleteMany(new Document());
	}

	/** Replaces the stored roles of the OpenCelium user, as an older login or an admin left them. */
	private void setStoredRoles(String userId, Set<String> roles) {
		mongo.updateFirst(new Query(where("_id").is(userId)), new Update().set(UserDocument.ROLES, List.copyOf(roles)),
				UserDocument.class);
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

	/** The claims of an ID token with the email, which the IdP verified. */
	private static Map<String, Object> verified(String email) {
		return Map.of("email", email, "email_verified", true);
	}

	private static String newSubject() {
		return UUID.randomUUID().toString();
	}

}
