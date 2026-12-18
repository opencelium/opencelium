package io.opencelium.core.auth.oidc;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import com.jayway.jsonpath.JsonPath;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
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

import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LdapRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.OidcLoginRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.fake.FakeIdp;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * An OIDC provider can have role mapping: the group claim and a role map. Core keeps them, and a read of the settings
 * shows them. An OIDC login with role mapping sets the roles of the OpenCelium user from the group claim of the ID
 * token: the roles of the mapped groups, and no other role. 2 groups with different roles give the 2 roles. The first
 * login, which makes the OpenCelium user, applies the role mapping too, and each later login removes each role that no
 * mapped group gives. When a login changes the roles of an OpenCelium user, core writes 1 log line with the user ID
 * and the new roles. The session JWT of the login has the stored roles.
 * <p>
 * Each text of the group claim is a group, when the claim is a text or a list of texts, and 2 groups are the same
 * only when the 2 texts are equal. A person without a mapped group gets only {@code MEMBER}. A claim of another form,
 * also a list with a mapped group and a value that is not a text, or no claim, gives 0 groups: the person gets only
 * {@code MEMBER}, and core writes 1 warning line with the user ID to the application log. An OpenCelium user with a
 * password keeps its roles at an OIDC login, also with role mapping, and also when the email-link option links it by
 * its email. An OpenCelium user without a password that the email-link option links gets the roles of the role map.
 * No response and no log line of a login shows a group of the person.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, no session, and the OIDC provider {@code kc}
 * of the fake IdP with the group claim {@code groups} and a role map that maps 1 group to {@code ADMIN} and 1 group to
 * {@code MEMBER}. The names of the groups are new and random, so that their absence in the log means something. The
 * tests read the roles of a session JWT with {@code GET /api/auth/me}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class OidcRoleMappingLoginTest {

	private static final String ISSUER_URL = "https://idp.example.com/realms/oc";

	private static final String CLIENT_ID = "core";

	private static final String PROVIDER_ID = "kc";

	private static final String GROUP_CLAIM = "groups";

	private static final FakeIdp IDP = new FakeIdp();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OidcRoleMappingLoginTest.class, () -> dataDir);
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

	/** The group that the role map maps to {@code ADMIN}. */
	private final String admins = newName("oc-admins");

	/** The group that the role map maps to {@code MEMBER}. */
	private final String staff = newName("oc-staff");

	/** A group that the role map does not name. */
	private final String visitors = newName("oc-visitors");

	static ClientHttpRequestFactory fakeIdp() {
		return IDP;
	}

	@BeforeEach
	void saveTheOidcProviderWithRoleMappingWithoutASessionOrAnotherUser() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.getCollection("oidc_logins").deleteMany(new Document());
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), UserDocument.class);
		IDP.reset();
		IDP.serveDiscoveryDocument(ISSUER_URL);
		IDP.registerClient(CLIENT_ID, clientSecret);
		OidcLoginRequests.saveProviderItems(mvc, List.of(withRoleMapping(
				OidcLoginRequests.provider(PROVIDER_ID, ISSUER_URL, CLIENT_ID, clientSecret))));
		mongo.getCollection("sessions").deleteMany(new Document());
	}

	@Test
	void patchKeepsTheGroupClaimAndTheRoleMapWhenAnAdminSavesTheOidcProvider() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult read = SettingsRequests.read(mvc, admin);

		assertThat(read).hasStatusOk();
		String provider = SettingsRequests.valuePath("oidc.providers") + "[0]";
		assertThat(read).bodyJson().extractingPath(provider + "['group-claim']").isEqualTo(GROUP_CLAIM);
		assertThat(read).bodyJson().extractingPath(provider + "['role-map']").asArray().hasSize(2);
		assertThat(read).bodyJson().extractingPath(provider + "['role-map'][0]['group']").isEqualTo(admins);
		assertThat(read).bodyJson().extractingPath(provider + "['role-map'][0]['role']").isEqualTo("ADMIN");
		assertThat(read).bodyJson().extractingPath(provider + "['role-map'][1]['group']").isEqualTo(staff);
		assertThat(read).bodyJson().extractingPath(provider + "['role-map'][1]['role']").isEqualTo("MEMBER");
	}

	@Test
	void callbackGivesTheNewOpenCeliumUserTheRolesOfItsTwoMappedGroupsWhenItLogsInTheFirstTime(CapturedOutput output) {
		int start = output.getAll().length();

		MvcTestResult me = LoginRequests.me(mvc, oidcLogin(newSubject(), groups(admins, staff, visitors)));

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactlyInAnyOrder("ADMIN", "MEMBER");
		assertThat(storedRoles(userIdOf(me))).as("the stored roles").containsExactlyInAnyOrder("ADMIN", "MEMBER");
		assertNoGroupIn(LoginRequests.bodyOf(me), "the response of the read of the current OpenCelium user");
		assertNoGroupIn(output.getAll().substring(start), "the log of the login");
	}

	@Test
	void callbackRemovesEachOtherRoleAndWritesTheNewRolesWithTheUserIdWhenTheOidcOpenCeliumUserLogsInAgain(
			CapturedOutput output) {
		String subject = newSubject();
		String userId = userIdOf(LoginRequests.me(mvc, oidcLogin(subject, groups(staff))));
		setStoredRoles(userId, Set.of("ADMIN", "MEMBER"));
		int start = output.getAll().length();

		MvcTestResult me = LoginRequests.me(mvc, oidcLogin(subject, groups(staff)));

		assertThat(userIdOf(me)).as("the OpenCelium user of the second login").isEqualTo(userId);
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("MEMBER");
		assertThat(storedRoles(userId)).as("the stored roles").containsExactly("MEMBER");
		String log = output.getAll().substring(start);
		assertThat(log.lines().filter(line -> line.contains(userId)).toList())
			.as("the log lines of the second login with the user ID")
			.singleElement()
			.satisfies(line -> assertThat(line).contains("MEMBER"));
		assertNoGroupIn(log, "the log of the second login");
	}

	@Test
	void callbackGivesTheRoleOfTheMappedGroupWhenTheGroupClaimIsOneText() {
		MvcTestResult me = LoginRequests.me(mvc, oidcLogin(newSubject(), Map.of(GROUP_CLAIM, admins)));

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("ADMIN");
		assertThat(storedRoles(userIdOf(me))).as("the stored roles").containsExactly("ADMIN");
	}

	@Test
	void callbackGivesOnlyMemberWhenNoTextOfTheGroupClaimIsEqualToAMappedGroup() {
		String subject = newSubject();
		String userId = userIdOf(LoginRequests.me(mvc, oidcLogin(subject, groups(visitors))));
		setStoredRoles(userId, Set.of("ADMIN"));

		MvcTestResult me = LoginRequests.me(mvc,
				oidcLogin(subject, groups(visitors, admins.toUpperCase(Locale.ROOT), " " + admins)));

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("MEMBER");
		assertThat(storedRoles(userId)).as("the stored roles").containsExactly("MEMBER");
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("idTokensWithoutAGroup")
	void callbackGivesOnlyMemberAndWritesOneWarningWithTheUserIdWhenTheIdTokenGivesNoGroup(String name,
			Map<String, Object> claims, CapturedOutput output) {
		assertOnlyMemberAndOneWarningWithTheUserIdAtASecondLogin(claims, output);
	}

	/**
	 * A list with a value that is not a text is a claim of another form, also when it holds the mapped group of
	 * {@code ADMIN}: it gives no group.
	 */
	@Test
	void callbackGivesOnlyMemberAndWritesOneWarningWithTheUserIdWhenTheGroupClaimMixesAMappedGroupAndANumber(
			CapturedOutput output) {
		assertOnlyMemberAndOneWarningWithTheUserIdAtASecondLogin(Map.of(GROUP_CLAIM, List.of(admins, 7)), output);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("rolesOfAnOpenCeliumUserWithAPassword")
	void callbackKeepsTheRolesOfAnOpenCeliumUserWithAPasswordWhenItsOidcLinkHasRoleMapping(String name,
			Set<String> roles, List<String> groupsOfThePerson) {
		String subject = newSubject();
		String bob = UserFixture.aUser(newName("bob"), UUID.randomUUID().toString())
			.withRoles(roles.toArray(String[]::new))
			.withOidcLink(ISSUER_URL, subject)
			.storeIn(tenantRunner, documents)
			.id();

		MvcTestResult me = LoginRequests.me(mvc,
				oidcLogin(subject, Map.of(GROUP_CLAIM, groupsOfThePerson.stream().map(this::group).toList())));

		assertThat(userIdOf(me)).as("the OpenCelium user of the login").isEqualTo(bob);
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactlyInAnyOrderElementsOf(roles);
		assertThat(storedRoles(bob)).as("the stored roles").containsExactlyInAnyOrderElementsOf(roles);
	}

	/** The email of the OpenCelium user comes from the fixture, as an admin sets it, and not from the user itself. */
	@Test
	void callbackKeepsTheRolesOfAnOpenCeliumUserWithAPasswordWhenTheEmailLinkLinksItAtAProviderWithRoleMapping() {
		String email = newName("bob") + "@example.com";
		String bob = UserFixture.aUser(newName("bob"), UUID.randomUUID().toString())
			.withEmail(email)
			.withRoles("MEMBER")
			.storeIn(tenantRunner, documents)
			.id();
		turnOnTheEmailLinkOption();
		String subject = newSubject();

		MvcTestResult me = LoginRequests.me(mvc, oidcLogin(subject, verifiedEmailAndGroups(email, admins)));

		assertThat(userIdOf(me)).as("the OpenCelium user of the login").isEqualTo(bob);
		assertThat(storedOidcLinks(bob)).as("the stored OIDC links")
			.contains(new UserDocument.OidcLink(ISSUER_URL, subject));
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("MEMBER");
		assertThat(storedRoles(bob)).as("the stored roles").containsExactly("MEMBER");
	}

	/** The email of the OpenCelium user comes from the fixture, as an admin sets it, and not from the user itself. */
	@Test
	void callbackGivesTheMappedRolesToAnOpenCeliumUserWithoutAPasswordWhenTheEmailLinkLinksIt() {
		String email = newName("dana") + "@example.com";
		String dana = UserFixture.aUserWithoutPassword(newName("dana"))
			.withEmail(email)
			.withRoles("MEMBER")
			.storeIn(tenantRunner, documents)
			.id();
		turnOnTheEmailLinkOption();
		String subject = newSubject();

		MvcTestResult me = LoginRequests.me(mvc, oidcLogin(subject, verifiedEmailAndGroups(email, admins)));

		assertThat(userIdOf(me)).as("the OpenCelium user of the login").isEqualTo(dana);
		assertThat(storedOidcLinks(dana)).as("the stored OIDC links")
			.contains(new UserDocument.OidcLink(ISSUER_URL, subject));
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("ADMIN");
		assertThat(storedRoles(dana)).as("the stored roles").containsExactly("ADMIN");
	}

	/**
	 * The name of each case and the claims of an ID token that give 0 groups: no group claim, and a group claim of a
	 * form other than a text or a list of texts.
	 */
	static Stream<Arguments> idTokensWithoutAGroup() {
		return Stream.of(arguments("no group claim", Map.of()),
				arguments("a number", Map.of(GROUP_CLAIM, 7)),
				arguments("a boolean", Map.of(GROUP_CLAIM, true)),
				arguments("an object", Map.of(GROUP_CLAIM, Map.of("name", "staff"))),
				arguments("a list with a number", Map.of(GROUP_CLAIM, List.of(7, 8))),
				arguments("a list of lists", Map.of(GROUP_CLAIM, List.of(List.of("staff")))));
	}

	/**
	 * The name of each case, the roles of a stored OpenCelium user with a password, and the groups of the person at
	 * the IdP, by their place in the role map: {@code admins} gives {@code ADMIN}, {@code staff} gives {@code MEMBER},
	 * and {@code visitors} is not mapped.
	 */
	static Stream<Arguments> rolesOfAnOpenCeliumUserWithAPassword() {
		return Stream.of(arguments("MEMBER with the group of ADMIN", Set.of("MEMBER"), List.of("admins")),
				arguments("ADMIN without a mapped group", Set.of("ADMIN"), List.of("visitors")),
				arguments("ADMIN with the group of MEMBER", Set.of("ADMIN"), List.of("staff")));
	}

	/**
	 * A first login with the mapped group of {@code ADMIN}, then a second login with the claims, which give no group:
	 * the OpenCelium user has only {@code MEMBER}, in the database and in the session JWT, and the log of the second
	 * login has exactly 1 warning line, with the user ID, and no group of the case.
	 */
	private void assertOnlyMemberAndOneWarningWithTheUserIdAtASecondLogin(Map<String, ?> claims,
			CapturedOutput output) {
		String subject = newSubject();
		String userId = userIdOf(LoginRequests.me(mvc, oidcLogin(subject, groups(admins))));
		int start = output.getAll().length();

		MvcTestResult me = LoginRequests.me(mvc, oidcLogin(subject, claims));

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("MEMBER");
		assertThat(storedRoles(userId)).as("the stored roles").containsExactly("MEMBER");
		assertThat(output.getAll().substring(start).lines().filter(line -> line.contains(" WARN ")))
			.as("the warning lines of the second login")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(userId));
		assertNoGroupIn(output.getAll().substring(start), "the log of the second login");
	}

	/** The random name of the group of the case, by its place in the role map. */
	private String group(String place) {
		return switch (place) {
			case "admins" -> admins;
			case "staff" -> staff;
			default -> visitors;
		};
	}

	/**
	 * The OIDC provider with role mapping: the group claim {@value #GROUP_CLAIM}, and a role map that maps the group
	 * {@link #admins} to {@code ADMIN} and the group {@link #staff} to {@code MEMBER}.
	 */
	private Map<String, Object> withRoleMapping(Map<String, Object> provider) {
		provider.put("group-claim", GROUP_CLAIM);
		provider.put("role-map",
				List.of(LdapRequests.roleMapItem(admins, "ADMIN"), LdapRequests.roleMapItem(staff, "MEMBER")));
		return provider;
	}

	/** A complete OIDC login of the person with the subject at {@value #PROVIDER_ID}; gives the session JWT. */
	private String oidcLogin(String subject, Map<String, ?> claims) {
		return OidcLoginRequests.logInAndExchange(mvc, IDP, PROVIDER_ID, subject, claims);
	}

	/** The text has no group of the case. */
	private void assertNoGroupIn(String text, String place) {
		assertThat(text).as(place)
			.doesNotContainIgnoringCase(admins)
			.doesNotContainIgnoringCase(staff)
			.doesNotContainIgnoringCase(visitors);
	}

	/**
	 * Saves the OIDC provider of the case again with its role mapping and the email-link option on; the case has no
	 * session of the save.
	 */
	private void turnOnTheEmailLinkOption() {
		Map<String, Object> provider = withRoleMapping(
				OidcLoginRequests.provider(PROVIDER_ID, ISSUER_URL, CLIENT_ID, clientSecret));
		provider.put("email-link", true);
		OidcLoginRequests.saveProviderItems(mvc, List.of(provider));
		mongo.getCollection("sessions").deleteMany(new Document());
	}

	private List<UserDocument.OidcLink> storedOidcLinks(String userId) {
		UserDocument stored = mongo.findById(userId, UserDocument.class);
		assertThat(stored).as("the stored OpenCelium user").isNotNull();
		return stored.oidcLinks();
	}

	/** Replaces the stored roles of the OpenCelium user, as an older login or an admin left them. */
	private void setStoredRoles(String userId, Set<String> roles) {
		mongo.updateFirst(new Query(where("_id").is(userId)), new Update().set("roles", List.copyOf(roles)),
				UserDocument.class);
	}

	private List<String> storedRoles(String userId) {
		UserDocument stored = mongo.findById(userId, UserDocument.class);
		assertThat(stored).as("the stored OpenCelium user").isNotNull();
		return List.copyOf(stored.roles());
	}

	/** The claims of an ID token with the email, which the IdP verified, and the group claim as a list of the groups. */
	private static Map<String, Object> verifiedEmailAndGroups(String email, String... groups) {
		return Map.of("email", email, "email_verified", true, GROUP_CLAIM, Arrays.asList(groups));
	}

	/** The claims of an ID token with the group claim as a list of the groups. */
	private static Map<String, Object> groups(String... groups) {
		return Map.of(GROUP_CLAIM, Arrays.asList(groups));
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

	/** A new random name with the prefix, which occurs nowhere else in the log. */
	private static String newName(String prefix) {
		return prefix + "-" + UUID.randomUUID().toString().substring(0, 13);
	}

	private static String newSubject() {
		return UUID.randomUUID().toString();
	}

}
