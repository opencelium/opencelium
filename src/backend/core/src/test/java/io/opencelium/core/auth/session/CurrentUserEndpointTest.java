package io.opencelium.core.auth.session;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.TokenFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * A valid session JWT opens the endpoint of the current OpenCelium user; a request without one gets the status code
 * 401 and no body, and the session JWT of a deleted user gets the error response of an ended session. The field
 * {@code totpOn} shows TOTP on only after the user confirmed a TOTP setup. The session JWTs come from a login of the
 * default admin of the setup, or of a user that a test stores; each test stores a user with its own username. The
 * TOTP code of a confirmation is the code of the time step of the test clock. The field {@code icon} holds the
 * fingerprint of the icon of the user, the same as the {@code ETag} of the icon, and {@code null} without an icon.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class CurrentUserEndpointTest {

	private static final Instant START = Instant.parse("2026-11-20T10:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration SESSION_JWT_LIFETIME = Duration.ofMinutes(15);

	/** The collection of the session records. */
	private static final String SESSIONS = "sessions";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, CurrentUserEndpointTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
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
	void resetTheClock() {
		CLOCK.set(START);
	}

	@Test
	void meGivesTheDataOfTheUserWhenTheSessionJwtIsValid() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);

		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.id").isEqualTo(theDefaultAdmin().id());
		assertThat(me).bodyJson().extractingPath("$.username").isEqualTo(SetupContext.DEFAULT_ADMIN_USERNAME);
		assertThat(me).bodyJson().extractingPath("$.tenantId").isEqualTo("self-host-tenant");
		assertThat(me).bodyJson().extractingPath("$.roles").asArray().containsExactly("ADMIN");
	}

	@Test
	void meGivesTheEmailWhenTheUserHasOne() {
		UserFixture.aUser("judy", "Judy-Password-1").withEmail("judy@example.com").storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, "judy", "Judy-Password-1");
		assertThat(login).as("the login of the user with an email").hasStatusOk();

		MvcTestResult me = LoginRequests.me(mvc, LoginRequests.sessionJwtOf(login));

		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.username").isEqualTo("judy");
		assertThat(me).bodyJson().extractingPath("$.email").isEqualTo("judy@example.com");
	}

	@Test
	void meHasNoPasswordHashWhenItGivesTheData() {
		MvcTestResult me = LoginRequests.me(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().doesNotHavePath("$.passwordHash").doesNotHavePath("$.password");
		assertThat(me).bodyText().doesNotContain(theDefaultAdmin().passwordHash());
	}

	@Test
	void meGivesStatus401WhenTheRequestHasNoToken() {
		MvcTestResult me = mvc.get().uri(LoginRequests.ME_PATH).exchange();

		assertThat(me).hasStatus(HttpStatus.UNAUTHORIZED).headers().hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
				values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(me).bodyText().isEmpty();
	}

	@Test
	void resourceMetadataGivesStatus401WhenTheRequestHasNoToken() {
		// Spring Security can open this endpoint by itself; no feature of core declares it open.
		MvcTestResult metadata = mvc.get().uri("/.well-known/oauth-protected-resource").exchange();

		assertThat(metadata).hasStatus(HttpStatus.UNAUTHORIZED).headers()
				.hasValue(HttpHeaders.WWW_AUTHENTICATE, "Bearer");
		assertThat(metadata).bodyText().isEmpty();
	}

	@Test
	void meGivesStatus401WhenTheSessionJwtIsExpired() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		CLOCK.set(START.plus(SESSION_JWT_LIFETIME).minusSeconds(1));
		assertThat(LoginRequests.me(mvc, sessionJwt)).hasStatusOk();

		CLOCK.set(START.plus(SESSION_JWT_LIFETIME).plusSeconds(1));
		assertThat(LoginRequests.me(mvc, sessionJwt)).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	void meGivesStatus401WhenAnotherKeySignedTheSessionJwt() {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String forged = TokenFixture.resignedWithANewKey(sessionJwt);

		assertThat(LoginRequests.me(mvc, sessionJwt)).hasStatusOk();
		assertThat(LoginRequests.me(mvc, forged)).hasStatus(HttpStatus.UNAUTHORIZED);
	}

	@Test
	@ExtendWith(OutputCaptureExtension.class)
	void meGivesSessionEndedWhenTheUserIsDeleted(CapturedOutput output) {
		UserDocument mallory = UserFixture.aUser("mallory", "Mallory-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, "mallory", "Mallory-Password-1");
		assertThat(login).as("the login before the delete").hasStatusOk();
		String sessionJwt = LoginRequests.sessionJwtOf(login);
		Document session = mongo.findOne(query(where("userId").is(mallory.id())), Document.class, SESSIONS);
		assertThat(session).as("the session record of the login").isNotNull();
		mongo.remove(query(where("_id").is(mallory.id())), UserDocument.class);

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);

		LoginRequests.assertProblem(me, HttpStatus.UNAUTHORIZED, "session-ended");
		assertThat(output.getOut().lines()).as("the log lines of the code").filteredOn(line -> line.contains(
				"session-ended")).singleElement().asString().contains(mallory.id()).contains(session.getString("_id"))
				.doesNotContain(sessionJwt);
	}

	@Test
	void meGivesTotpOnFalseWhenTheUserHasNoTotpData() {
		String sessionJwt = sessionJwtOfANewUser("trudy", "Trudy-Password-1");

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);

		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.totpOn").isEqualTo(false);
	}

	@Test
	void meGivesTotpOnFalseWhenTheTotpSetupIsNotConfirmed() {
		String sessionJwt = sessionJwtOfANewUser("victor", "Victor-Password-1");
		assertThat(LoginRequests.totpSetup(mvc, sessionJwt)).as("the TOTP setup").hasStatusOk();

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);

		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.totpOn").isEqualTo(false);
	}

	@Test
	void meGivesTotpOnTrueWhenTotpIsOn() {
		String sessionJwt = sessionJwtOfANewUser("wendy", "Wendy-Password-1");
		LoginRequests.turnOnTotp(mvc, sessionJwt, CLOCK.instant());

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);

		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.totpOn").isEqualTo(true);
	}

	@Test
	void meGivesIconNullWhenTheUserHasNoIcon() {
		String sessionJwt = sessionJwtOfANewUser("ivy", "Ivy-Password-1");

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);

		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().hasPath("$.icon");
		assertThat(me).bodyJson().extractingPath("$.icon").isNull();
	}

	@Test
	void meGivesTheFingerprintOfTheIconWhenTheUserHasAnIcon() {
		String sessionJwt = sessionJwtOfANewUser("isaac", "Isaac-Password-1");
		String fingerprint = IconRequests.setMyIcon(mvc, sessionJwt, ImageFiles.png(2000, 1000));
		MvcTestResult icon = IconRequests.get(mvc, sessionJwt, IconRequests.USERS, IconRequests.ME);
		assertThat(icon).as("the read of the icon").hasStatusOk().headers().hasValue(HttpHeaders.ETAG,
				"\"" + fingerprint + "\"");

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);

		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.icon").isEqualTo(fingerprint);
	}

	@Test
	void meGivesIconNullWhenTheIconIsRemoved() {
		String sessionJwt = sessionJwtOfANewUser("irene", "Irene-Password-1");
		IconRequests.setMyIcon(mvc, sessionJwt, ImageFiles.png(2000, 1000));
		assertThat(IconRequests.delete(mvc, sessionJwt, IconRequests.USERS, IconRequests.ME)).as("the removal")
			.hasStatus(HttpStatus.NO_CONTENT);

		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);

		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().hasPath("$.icon");
		assertThat(me).bodyJson().extractingPath("$.icon").isNull();
	}

	private String sessionJwtOfANewUser(String username, String password) {
		UserFixture.aUser(username, password).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of %s", username).hasStatusOk();
		return LoginRequests.sessionJwtOf(login);
	}

	private UserDocument theDefaultAdmin() {
		UserDocument admin = mongo.findOne(query(where("username").is(SetupContext.DEFAULT_ADMIN_USERNAME)),
				UserDocument.class);
		assertThat(admin).as("the default admin of the setup").isNotNull();
		return admin;
	}

}
