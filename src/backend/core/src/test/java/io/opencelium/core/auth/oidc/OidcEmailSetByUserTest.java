package io.opencelium.core.auth.oidc;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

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
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fake.FakeIdp;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.OidcLoginRequests.assertErrorRedirect;
import static io.opencelium.core.testsupport.OidcLoginRequests.callback;
import static io.opencelium.core.testsupport.OidcLoginRequests.logInAtTheIdp;
import static io.opencelium.core.testsupport.OidcLoginRequests.loginCodeOf;
import static io.opencelium.core.testsupport.OidcLoginRequests.newLoginVerifierHash;
import static io.opencelium.core.testsupport.OidcLoginRequests.saveProviders;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The email link of an OIDC login does not trust an email that the OpenCelium user set itself with the change of its
 * own email: nobody examined that the user owns it. An ID token with that email, verified by the IdP, gives no
 * OpenCelium user through the email link. Core must then make a new OpenCelium user with an email that another
 * OpenCelium user has, so it starts no session and redirects the browser to the error target of {@code email-taken}.
 * The OpenCelium user with the email gets no OIDC link, and core makes no OpenCelium user. When an admin changes the
 * email later, the email link trusts the new email again.
 * <p>
 * Each case starts with the OIDC provider {@code kc} with the email-link option on, the default admin as the only
 * OpenCelium user, and no session: the save of the OIDC provider needs a session of the default admin. Each case stores
 * the local OpenCelium user {@code erin}, which logs in with its password and changes its own email.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class OidcEmailSetByUserTest {

	private static final String ISSUER_URL = "https://idp.example.com/realms/oc";

	private static final String CLIENT_ID = "core";

	private static final String ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String ERIN = "erin";

	/** The email of {@code erin} after the change of its own email. */
	private static final String OWN_EMAIL = "erin@example.com";

	/** The email that an admin gives {@code erin} after the change of its own email. */
	private static final String ADMIN_EMAIL = "erin.admin@example.com";

	private static final FakeIdp IDP = new FakeIdp();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, OidcEmailSetByUserTest.class, () -> dataDir);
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

	static ClientHttpRequestFactory fakeIdp() {
		return IDP;
	}

	@BeforeEach
	void saveTheProviderWithTheEmailLinkOptionWithoutASessionOrAnotherUser() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.getCollection("oidc_logins").deleteMany(new Document());
		mongo.remove(new Query(where("username").ne(ADMIN)), "users");
		IDP.reset();
		IDP.serveDiscoveryDocument(ISSUER_URL);
		IDP.registerClient(CLIENT_ID, clientSecret);
		saveProviders(mvc, CLIENT_ID, clientSecret, Map.of("kc", ISSUER_URL), Set.of("kc"));
		mongo.getCollection("sessions").deleteMany(new Document());
	}

	@ParameterizedTest
	@ValueSource(strings = { OWN_EMAIL, "Erin@Example.COM" })
	void callbackRedirectsToTheErrorTargetOfEmailTakenWithoutASessionOrALinkWhenTheUserSetTheVerifiedEmailItself(
			String verifiedEmail) {
		UserDocument erin = storeErinWithItsOwnEmail();
		UserDocument erinBefore = stored(erin.id());
		long sessionsBefore = sessionCount();

		MvcTestResult callback = callback(mvc, logInAtTheIdp(mvc, IDP, "kc", newLoginVerifierHash(),
				UUID.randomUUID().toString(), verified(verifiedEmail)));

		assertErrorRedirect(callback, "email-taken");
		assertThat(sessionCount()).as("the sessions after the login").isEqualTo(sessionsBefore);
		assertThat(stored(erin.id())).as("the OpenCelium user with the email, as before the login")
			.isEqualTo(erinBefore);
		assertThat(newUsers()).as("the OpenCelium users other than the default admin")
			.extracting(user -> String.valueOf(user.get("_id")))
			.containsExactly(erin.id());
	}

	@Test
	void callbackGivesTheOidcLinkToTheUserWithTheEmailWhenAnAdminChangedTheEmailAfterTheUserSetItsOwnEmail() {
		UserDocument erin = storeErinWithItsOwnEmail();
		MvcTestResult change = UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), erin.id(),
				UserRequests.jsonBody(Map.of(UserRequests.EMAIL, ADMIN_EMAIL)));
		assertThat(change).as("the change of the email of erin by the default admin").hasStatusOk();
		String subject = UUID.randomUUID().toString();

		MvcTestResult callback = callback(mvc,
				logInAtTheIdp(mvc, IDP, "kc", newLoginVerifierHash(), subject, verified(ADMIN_EMAIL)));

		assertThat(loginCodeOf(callback)).as("the login code").isNotBlank();
		assertThat(stored(erin.id()).oidcLinks()).as("the OIDC links of erin")
			.containsExactly(new UserDocument.OidcLink(ISSUER_URL, subject));
		assertThat(newUsers()).as("the OpenCelium users other than the default admin").hasSize(1);
	}

	@ParameterizedTest
	@ValueSource(strings = { OWN_EMAIL, "Erin@Example.COM" })
	void callbackRedirectsToTheErrorTargetOfEmailTakenWhenAnAdminSentTheEmailOfTheUserAgainWithAChangeOfTheRoles(
			String sentEmail) {
		UserDocument erin = storeErinWithItsOwnEmail();
		MvcTestResult change = UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), erin.id(),
				UserRequests.jsonBody(Map.of(UserRequests.EMAIL, sentEmail, UserRequests.ROLES, List.of(Roles.ADMIN))));
		assertThat(change).as("the change of the roles of erin by the default admin").hasStatusOk();
		UserDocument erinBefore = stored(erin.id());
		assertThat(erinBefore.roles()).as("the roles of erin after the change").containsExactly(Roles.ADMIN);
		long sessionsBefore = sessionCount();

		MvcTestResult callback = callback(mvc, logInAtTheIdp(mvc, IDP, "kc", newLoginVerifierHash(),
				UUID.randomUUID().toString(), verified(OWN_EMAIL)));

		assertErrorRedirect(callback, "email-taken");
		assertThat(sessionCount()).as("the sessions after the login").isEqualTo(sessionsBefore);
		assertThat(stored(erin.id())).as("the OpenCelium user with the email, as before the login")
			.isEqualTo(erinBefore);
	}

	@Test
	void callbackRedirectsToTheErrorTargetOfEmailTakenWhenAnAdminSentOnlyTheEmailOfTheUserAgain() {
		UserDocument erin = storeErinWithItsOwnEmail();
		UserDocument erinBefore = stored(erin.id());
		MvcTestResult change = UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), erin.id(),
				UserRequests.jsonBody(Map.of(UserRequests.EMAIL, OWN_EMAIL)));
		assertThat(change).as("the change of erin by the default admin").hasStatusOk();
		assertThat(stored(erin.id())).as("erin after the change with its own email").isEqualTo(erinBefore);

		MvcTestResult callback = callback(mvc, logInAtTheIdp(mvc, IDP, "kc", newLoginVerifierHash(),
				UUID.randomUUID().toString(), verified(OWN_EMAIL)));

		assertErrorRedirect(callback, "email-taken");
		assertThat(stored(erin.id()).oidcLinks()).as("the OIDC links of erin").isEmpty();
	}

	/**
	 * Stores the local OpenCelium user {@code erin} with an email that an admin gave, logs it in with its password, and
	 * changes its own email to {@value #OWN_EMAIL} with that session.
	 */
	private UserDocument storeErinWithItsOwnEmail() {
		String password = "Erin-Password-" + UUID.randomUUID();
		UserDocument erin = UserFixture.aUser(ERIN, password)
			.withEmail("erin.start@example.com")
			.withRoles(Roles.MEMBER)
			.storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, ERIN, password);
		assertThat(login).as("the local login of erin").hasStatusOk();
		MvcTestResult change = UserRequests.changeOwnEmail(mvc, LoginRequests.sessionJwtOf(login), password,
				OWN_EMAIL);
		assertThat(change).as("the change of the own email of erin").hasStatus(HttpStatus.NO_CONTENT);
		return erin;
	}

	/** The claims of an ID token with the email, which the IdP verified. */
	private static Map<String, Object> verified(String email) {
		return Map.of("email", email, "email_verified", true);
	}

	private UserDocument stored(String id) {
		UserDocument user = mongo.findById(id, UserDocument.class);
		assertThat(user).as("the user %s", id).isNotNull();
		return user;
	}

	private long sessionCount() {
		return mongo.getCollection("sessions").countDocuments();
	}

	private List<Document> newUsers() {
		return mongo.getCollection("users")
			.find(new Document("username", new Document("$ne", ADMIN)))
			.into(new ArrayList<>());
	}

}
