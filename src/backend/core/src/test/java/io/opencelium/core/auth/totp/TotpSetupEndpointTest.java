package io.opencelium.core.auth.totp;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.secrets.keys.TokenSignature;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.SessionJwtFixture;
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.TotpState;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * A local OpenCelium user starts the TOTP setup with its session JWT and gets a new TOTP secret: its Base32 text and
 * its otpauth URI. Core keeps the TOTP secret as a secret of the tenant, and the user document holds its secret
 * reference in an unconfirmed TOTP setup. A second setup replaces the unconfirmed TOTP secret, and core deletes the
 * replaced secret. A user with TOTP on gets the problem {@code totp-on}, and its TOTP data stays. An OpenCelium user
 * with an OIDC link gets the problem {@code totp-not-available}, also when it has a password. An OpenCelium user
 * without a password in core gets the same problem: that is the form of an LDAP OpenCelium user and of a user that an
 * OIDC login made.
 * <p>
 * The session JWTs come from a login of a user that a test stores. A user without a password cannot log in, so its
 * session JWT comes from the fixture, signed for its user ID. The test reads the stored user and the secrets of the
 * tenant with the plain template, and a plaintext through the secret provider of the context. The clock of the
 * application is the system clock, so a confirmation sends the TOTP code of the current time. Core also accepts the
 * code of the time step before the current one, so the code stays correct when the time step changes during a case.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpSetupEndpointTest {

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String ISSUER = "OpenCelium";

	private static final String ISSUER_URL = "https://idp.example.com/realms/oc";

	private static final String SUBJECT = "5d4c3b2a-1f0e-4d9c-8b7a-6f5e4d3c2b1a";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpSetupEndpointTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	SecretProvider secrets;

	@Autowired
	TokenSignature signature;

	/** Each case starts with the default admin as the only OpenCelium user, and without a secret of the tenant. */
	@BeforeEach
	void removeTheUsersAndTheSecretsOfAnotherCase() {
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), "users");
		mongo.getCollection(TENANT_SECRETS).deleteMany(new Document());
	}

	@Test
	void setupGivesATotpSecretAndItsOtpauthUriWhenTheUserIsLocal() {
		UserFixture.aUser("judy", "Judy-Password-1").storeIn(tenantRunner, documents);

		MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwtOf("judy", "Judy-Password-1"));

		assertThat(setup).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		String totpSecret = LoginRequests.totpSecretOf(setup);
		assertThat(totpSecret).matches("[A-Z2-7]+=*");
		URI otpauthUri = URI.create(LoginRequests.otpauthUriOf(setup));
		assertThat(otpauthUri.getScheme()).isEqualTo("otpauth");
		assertThat(otpauthUri.getHost()).isEqualTo("totp");
		assertThat(otpauthUri.getPath()).as("the label of the otpauth URI").isIn("/judy", "/" + ISSUER + ":judy");
		Map<String, String> parameters = parametersOf(otpauthUri);
		assertThat(parameters).containsEntry("issuer", ISSUER).containsKey("secret");
		assertThat(TotpFixture.secretBytes(parameters.get("secret"))).as("the TOTP secret of the otpauth URI")
			.isEqualTo(TotpFixture.secretBytes(totpSecret));
	}

	@Test
	void setupGivesTheHeaderCacheControlNoStoreWhenItGivesATotpSecret() {
		UserFixture.aUser("judy", "Judy-Password-1").storeIn(tenantRunner, documents);

		MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwtOf("judy", "Judy-Password-1"));

		assertThat(setup).hasStatusOk();
		assertThat(setup).headers().hasHeaderSatisfying(HttpHeaders.CACHE_CONTROL,
				values -> assertThat(String.join(",", values)).contains("no-store"));
	}

	@Test
	void setupKeepsTheTotpSecretOfTheResponseInAnUnconfirmedSetupWhenTheUserIsLocal() {
		UserFixture.aUser("judy", "Judy-Password-1").storeIn(tenantRunner, documents);

		MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwtOf("judy", "Judy-Password-1"));

		assertThat(setup).hasStatusOk();
		UserDocument.Totp totp = totpOf("judy");
		assertThat(totp.state()).isEqualTo(TotpState.SETUP);
		assertThat(totp.secret().owner()).isEqualTo(TenantId.SELF_HOST);
		assertThat(plaintextOf(totp.secret())).as("the kept TOTP secret")
			.isEqualTo(TotpFixture.secretBytes(LoginRequests.totpSecretOf(setup)));
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsExactly(totp.secret().id());
	}

	@Test
	void setupReplacesTheUnconfirmedTotpSecretWhenTheUserStartsASecondSetup() {
		UserFixture.aUser("judy", "Judy-Password-1").storeIn(tenantRunner, documents);
		String sessionJwt = sessionJwtOf("judy", "Judy-Password-1");
		MvcTestResult first = LoginRequests.totpSetup(mvc, sessionJwt);
		assertThat(first).as("the first setup").hasStatusOk();
		SecretReference firstSecret = totpOf("judy").secret();

		MvcTestResult second = LoginRequests.totpSetup(mvc, sessionJwt);

		assertThat(second).as("the second setup").hasStatusOk();
		assertThat(LoginRequests.totpSecretOf(second)).isNotEqualTo(LoginRequests.totpSecretOf(first));
		UserDocument.Totp totp = totpOf("judy");
		assertThat(totp.state()).isEqualTo(TotpState.SETUP);
		assertThat(totp.secret()).isNotEqualTo(firstSecret);
		assertThat(plaintextOf(totp.secret())).as("the kept TOTP secret")
			.isEqualTo(TotpFixture.secretBytes(LoginRequests.totpSecretOf(second)));
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsExactly(totp.secret().id());
	}

	@Test
	void setupChangesNoTotpDataOfAnotherUserWhenAUserStartsTheSetup() {
		UserFixture.aUser("judy", "Judy-Password-1").storeIn(tenantRunner, documents);
		UserFixture.aUser("mallory", "Mallory-Password-1").storeIn(tenantRunner, documents);

		MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwtOf("judy", "Judy-Password-1"));

		assertThat(setup).hasStatusOk();
		assertThat(storedUser("mallory").totp()).as("the TOTP data of the other user").isNull();
	}

	@Test
	void setupGivesTotpOnAndKeepsTheTotpDataWhenTotpIsOn() {
		UserFixture.aUser("judy", "Judy-Password-1").storeIn(tenantRunner, documents);
		String sessionJwt = sessionJwtOf("judy", "Judy-Password-1");
		MvcTestResult first = LoginRequests.totpSetup(mvc, sessionJwt);
		assertThat(first).as("the first setup").hasStatusOk();
		String totpSecret = LoginRequests.totpSecretOf(first);
		MvcTestResult confirm = LoginRequests.totpConfirm(mvc, sessionJwt, TotpFixture.code(totpSecret, Instant.now()));
		assertThat(confirm).as("the confirmation of the first setup").hasStatusOk();
		SecretReference confirmedSecret = totpOf("judy").secret();
		List<String> secretsOfTheConfirmation = tenantSecretIds();

		MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwt);

		LoginRequests.assertProblem(setup, HttpStatus.CONFLICT, "totp-on");
		assertThat(setup).bodyJson().doesNotHavePath("$.totpSecret").doesNotHavePath("$.otpauthUri");
		assertThat(totpOf("judy").secret()).as("the TOTP secret of the user").isEqualTo(confirmedSecret);
		assertThat(plaintextOf(confirmedSecret)).as("the kept TOTP secret")
			.isEqualTo(TotpFixture.secretBytes(totpSecret));
		assertThat(tenantSecretIds()).as("the secrets of the tenant")
			.containsExactlyInAnyOrderElementsOf(secretsOfTheConfirmation);
		assertThat(LoginRequests.totpOnOf(LoginRequests.me(mvc, sessionJwt))).as("TOTP of the user").isTrue();
	}

	@Test
	void setupGivesTotpNotAvailableWhenTheUserHasAnOidcLink() {
		UserDocument olivia = UserFixture.aUser("olivia", "Olivia-Password-1").withOidcLink(ISSUER_URL, SUBJECT)
			.storeIn(tenantRunner, documents);
		String sessionJwt = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, olivia.id(), Set.of());

		MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwt);

		LoginRequests.assertProblem(setup, HttpStatus.CONFLICT, "totp-not-available");
		assertThat(setup).bodyJson().doesNotHavePath("$.totpSecret").doesNotHavePath("$.otpauthUri");
		assertThat(storedUser("olivia").totp()).as("the TOTP data of the user").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
	}

	@Test
	void setupGivesTotpNotAvailableWhenTheUserHasNoPassword() {
		UserDocument lena = UserFixture.aUserWithoutPassword("lena").storeIn(tenantRunner, documents);
		String sessionJwt = SessionJwtFixture.sessionJwt(signature, TenantId.SELF_HOST, lena.id(), Set.of());
		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);
		assertThat(me).as("the current user of the session JWT").hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$.id").isEqualTo(lena.id());

		MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwt);

		LoginRequests.assertProblem(setup, HttpStatus.CONFLICT, "totp-not-available");
		assertThat(setup).bodyJson().doesNotHavePath("$.totpSecret").doesNotHavePath("$.otpauthUri");
		assertThat(storedUser("lena").totp()).as("the TOTP data of the user").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
	}

	private String sessionJwtOf(String username, String password) {
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of %s", username).hasStatusOk();
		return LoginRequests.sessionJwtOf(login);
	}

	private UserDocument storedUser(String username) {
		UserDocument user = mongo.findOne(query(where("username").is(username)), UserDocument.class);
		assertThat(user).as("the stored user %s", username).isNotNull();
		return user;
	}

	private UserDocument.Totp totpOf(String username) {
		UserDocument.Totp totp = storedUser(username).totp();
		assertThat(totp).as("the TOTP data of the user %s", username).isNotNull();
		return totp;
	}

	private byte[] plaintextOf(SecretReference reference) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> secrets.read(reference));
	}

	private List<String> tenantSecretIds() {
		return mongo.getCollection(TENANT_SECRETS).find().map(secret -> String.valueOf(secret.get("_id")))
			.into(new ArrayList<>());
	}

	/** The parameters of the query of the URI, each value after the percent-decoding. */
	private static Map<String, String> parametersOf(URI uri) {
		Map<String, String> parameters = new LinkedHashMap<>();
		assertThat(uri.getRawQuery()).as("the query of the otpauth URI").isNotBlank();
		for (String pair : uri.getRawQuery().split("&")) {
			int separator = pair.indexOf('=');
			assertThat(separator).as("the separator of the parameter %s", pair).isPositive();
			parameters.put(pair.substring(0, separator),
					URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8));
		}
		return parameters;
	}

}
