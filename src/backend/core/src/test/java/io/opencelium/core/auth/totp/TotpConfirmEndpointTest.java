package io.opencelium.core.auth.totp;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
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
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.secret.SecretProvider;
import io.opencelium.common.secret.SecretReference;
import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.auth.AuthError;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;
import static org.springframework.data.mongodb.core.query.Query.query;

/**
 * A local OpenCelium user confirms its TOTP setup with its session JWT and a TOTP code of the TOTP secret of the setup.
 * A correct TOTP code turns on TOTP, and the response holds 10 new recovery codes of 10 digits; no other response shows
 * them. Core keeps each recovery code as 1 secret of the tenant, next to the TOTP secret, and the TOTP data of the user
 * document names each of these secrets and holds the time step of the accepted code, so that the code is not accepted
 * again. A wrong TOTP code, also a code of a replaced TOTP secret, gets the problem {@code invalid-totp-code} and keeps
 * TOTP off; so does a code of another form than 6 digits, up to 256 characters. A body that is not JSON, without a code
 * or with a longer code gets the problem {@code bad-request}. A user without a TOTP setup in progress, also a user
 * with TOTP on, gets the problem {@code no-totp-setup}.
 * <p>
 * The clock of the application is the test clock, so the TOTP code of a test is the code of the time step of that
 * clock, as the authenticator app of the person calculates it. The session JWTs come from a login of a user that a
 * test stores. The test reads the stored user and the secrets of the tenant with the plain template, and a plaintext
 * through the secret provider of the context.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class TotpConfirmEndpointTest {

	private static final String TENANT_SECRETS = "tenant_secrets";

	private static final String USERS = "users";

	private static final int RECOVERY_CODES = 10;

	/** The longest TOTP code that core reads from a body; a longer one makes the body not valid. */
	private static final int MAX_CODE_LENGTH = 256;

	/** 10 seconds into a time step of 30 seconds. */
	private static final Instant START = Instant.parse("2026-11-20T10:00:10Z");

	private static final MutableClock CLOCK = new MutableClock(START);

	private static final Duration TIME_STEP = Duration.ofSeconds(30);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, TotpConfirmEndpointTest.class, () -> dataDir);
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

	@Autowired
	SecretProvider secrets;

	/**
	 * Each case starts at the same time, with the default admin as the only OpenCelium user, and without a secret of
	 * the tenant.
	 */
	@BeforeEach
	void resetTheClockTheUsersAndTheSecrets() {
		CLOCK.set(START);
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), USERS);
		mongo.getCollection(TENANT_SECRETS).deleteMany(new Document());
	}

	@Test
	void confirmGivesTenRecoveryCodesOfTenDigitsWhenTheTotpCodeIsCorrect() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));

		MvcTestResult confirm = confirmWithTheCodeOfTheApp(sessionJwt, totpSecret);

		assertThat(confirm).hasStatusOk().hasContentTypeCompatibleWith(MediaType.APPLICATION_JSON);
		List<String> recoveryCodes = LoginRequests.recoveryCodesOf(confirm);
		assertThat(recoveryCodes).hasSize(RECOVERY_CODES).doesNotHaveDuplicates()
			.allSatisfy(code -> assertThat(code).matches("[0-9]{10}"));
	}

	@Test
	void confirmGivesTheHeaderCacheControlNoStoreWhenItGivesRecoveryCodes() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));

		MvcTestResult confirm = confirmWithTheCodeOfTheApp(sessionJwt, totpSecret);

		assertThat(confirm).hasStatusOk();
		assertThat(confirm).headers().hasHeaderSatisfying(HttpHeaders.CACHE_CONTROL,
				values -> assertThat(String.join(",", values)).contains("no-store"));
	}

	@Test
	void confirmTurnsOnTotpWhenTheTotpCodeIsCorrect() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));
		assertThat(totpOnOf(sessionJwt)).as("TOTP of the user before the confirmation").isFalse();

		MvcTestResult confirm = confirmWithTheCodeOfTheApp(sessionJwt, totpSecret);

		assertThat(confirm).hasStatusOk();
		assertThat(totpOnOf(sessionJwt)).as("TOTP of the user after the confirmation").isTrue();
	}

	@Test
	void confirmTurnsOnTotpWhenTheTotpCodeIsTheCodeOfTheTimeStepBefore() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));
		String codeOfTheApp = TotpFixture.code(totpSecret, CLOCK.instant());
		CLOCK.advance(TIME_STEP);

		MvcTestResult confirm = LoginRequests.totpConfirm(mvc, sessionJwt, codeOfTheApp);

		assertThat(confirm).hasStatusOk();
		assertThat(LoginRequests.recoveryCodesOf(confirm)).hasSize(RECOVERY_CODES);
		assertThat(totpOnOf(sessionJwt)).as("TOTP of the user after the confirmation").isTrue();
	}

	@Test
	void confirmKeepsTheTotpSecretAndEachRecoveryCodeAsASecretOfTheTenantWhenTheTotpCodeIsCorrect() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));
		SecretReference setupSecret = totpOf("judy").secret();

		MvcTestResult confirm = confirmWithTheCodeOfTheApp(sessionJwt, totpSecret);

		assertThat(confirm).hasStatusOk();
		List<String> recoveryCodes = LoginRequests.recoveryCodesOf(confirm);
		assertThat(totpOf("judy").secret()).as("the TOTP secret of the user").isEqualTo(setupSecret);
		List<String> secretIds = tenantSecretIds();
		assertThat(secretIds).as("the secrets of the tenant").hasSize(1 + RECOVERY_CODES).contains(setupSecret.id());
		List<String> keptCodes = new ArrayList<>();
		for (String id : secretIds) {
			byte[] plaintext = plaintextOf(new SecretReference(TenantId.SELF_HOST, id));
			if (id.equals(setupSecret.id())) {
				assertThat(plaintext).as("the kept TOTP secret").isEqualTo(TotpFixture.secretBytes(totpSecret));
			}
			else {
				keptCodes.add(new String(plaintext, StandardCharsets.US_ASCII));
			}
		}
		assertThat(keptCodes).as("the kept recovery codes").containsExactlyInAnyOrderElementsOf(recoveryCodes);
		assertThat(textsOfTheTotpData("judy")).as("the values of the TOTP data of the user document")
			.containsAll(secretIds);
	}

	@Test
	void confirmKeepsTheAcceptedTimeStepInTheTotpDataWhenTheTotpCodeIsCorrect() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));

		MvcTestResult confirm = confirmWithTheCodeOfTheApp(sessionJwt, totpSecret);

		assertThat(confirm).hasStatusOk();
		assertThat(numbersOfTheTotpData("judy")).as("the numbers of the TOTP data of the user document")
			.contains(TotpFixture.timeStep(CLOCK.instant()));
	}

	@Test
	void confirmKeepsTheTimeStepOfTheCodeInTheTotpDataWhenTheTotpCodeIsTheCodeOfTheTimeStepBefore() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));
		long stepOfTheCode = TotpFixture.timeStep(CLOCK.instant());
		String codeOfTheApp = TotpFixture.code(totpSecret, CLOCK.instant());
		CLOCK.advance(TIME_STEP);
		long stepOfTheClock = TotpFixture.timeStep(CLOCK.instant());

		MvcTestResult confirm = LoginRequests.totpConfirm(mvc, sessionJwt, codeOfTheApp);

		assertThat(confirm).hasStatusOk();
		assertThat(numbersOfTheTotpData("judy")).as("the numbers of the TOTP data of the user document")
			.contains(stepOfTheCode).doesNotContain(stepOfTheClock);
	}

	@Test
	void confirmKeepsNoRecoveryCodeInTheUserDocumentWhenTheTotpCodeIsCorrect() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));

		MvcTestResult confirm = confirmWithTheCodeOfTheApp(sessionJwt, totpSecret);

		assertThat(confirm).hasStatusOk();
		String userDocument = rawUser("judy").toJson();
		assertThat(LoginRequests.recoveryCodesOf(confirm)).as("the recovery codes")
			.noneSatisfy(code -> assertThat(userDocument).containsPattern(TotpFixture.asAWholeNumber(code)));
	}

	@Test
	void confirmGivesInvalidTotpCodeAndKeepsTotpOffWhenTheTotpCodeIsWrong() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));
		SecretReference setupSecret = totpOf("judy").secret();

		MvcTestResult confirm = LoginRequests.totpConfirm(mvc, sessionJwt,
				TotpFixture.wrongCode(totpSecret, CLOCK.instant()));

		LoginRequests.assertProblem(confirm, HttpStatus.BAD_REQUEST, "invalid-totp-code");
		assertThat(confirm).bodyJson().doesNotHavePath("$.recoveryCodes");
		assertThat(totpOnOf(sessionJwt)).as("TOTP of the user").isFalse();
		UserDocument.Totp totp = totpOf("judy");
		assertThat(totp.state()).isEqualTo(UserDocument.TotpState.SETUP);
		assertThat(totp.secret()).isEqualTo(setupSecret);
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsExactly(setupSecret.id());
	}

	@Test
	void confirmGivesInvalidTotpCodeAndKeepsTotpOffWhenTheCodeIsOfAReplacedTotpSecret() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String replacedSecret = LoginRequests.totpSecretOf(setup(sessionJwt));
		setup(sessionJwt);
		SecretReference secondSecret = totpOf("judy").secret();

		MvcTestResult confirm = confirmWithTheCodeOfTheApp(sessionJwt, replacedSecret);

		LoginRequests.assertProblem(confirm, HttpStatus.BAD_REQUEST, "invalid-totp-code");
		assertThat(confirm).bodyJson().doesNotHavePath("$.recoveryCodes");
		assertThat(totpOnOf(sessionJwt)).as("TOTP of the user").isFalse();
		UserDocument.Totp totp = totpOf("judy");
		assertThat(totp.state()).isEqualTo(UserDocument.TotpState.SETUP);
		assertThat(totp.secret()).isEqualTo(secondSecret);
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsExactly(secondSecret.id());
	}

	@Test
	void confirmTurnsOnTotpWhenACorrectTotpCodeFollowsAWrongOne() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));
		MvcTestResult wrong = LoginRequests.totpConfirm(mvc, sessionJwt,
				TotpFixture.wrongCode(totpSecret, CLOCK.instant()));
		LoginRequests.assertProblem(wrong, HttpStatus.BAD_REQUEST, "invalid-totp-code");

		MvcTestResult confirm = confirmWithTheCodeOfTheApp(sessionJwt, totpSecret);

		assertThat(confirm).hasStatusOk();
		assertThat(LoginRequests.recoveryCodesOf(confirm)).hasSize(RECOVERY_CODES);
		assertThat(totpOnOf(sessionJwt)).as("TOTP of the user").isTrue();
	}

	@Test
	void confirmGivesNoTotpSetupWhenTheUserHasNoTotpData() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");

		MvcTestResult confirm = LoginRequests.totpConfirm(mvc, sessionJwt, "123456");

		LoginRequests.assertProblem(confirm, HttpStatus.CONFLICT, "no-totp-setup");
		assertThat(confirm).bodyJson().doesNotHavePath("$.recoveryCodes");
		assertThat(storedUser("judy").totp()).as("the TOTP data of the user").isNull();
		assertThat(tenantSecretIds()).as("the secrets of the tenant").isEmpty();
	}

	@Test
	void confirmGivesNoTotpSetupAndNoRecoveryCodesWhenTotpIsOn() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));
		MvcTestResult first = confirmWithTheCodeOfTheApp(sessionJwt, totpSecret);
		assertThat(first).as("the first confirmation").hasStatusOk();
		List<String> secretsOfTheFirstConfirmation = tenantSecretIds();
		CLOCK.advance(TIME_STEP);

		MvcTestResult second = confirmWithTheCodeOfTheApp(sessionJwt, totpSecret);

		LoginRequests.assertProblem(second, HttpStatus.CONFLICT, "no-totp-setup");
		assertThat(second).bodyJson().doesNotHavePath("$.recoveryCodes");
		assertThat(tenantSecretIds()).as("the secrets of the tenant")
			.containsExactlyInAnyOrderElementsOf(secretsOfTheFirstConfirmation);
		assertThat(totpOnOf(sessionJwt)).as("TOTP of the user").isTrue();
	}

	@Test
	void confirmShowsTheRecoveryCodesInNoOtherResponseWhenTotpIsOn() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(sessionJwt));
		MvcTestResult confirm = confirmWithTheCodeOfTheApp(sessionJwt, totpSecret);
		assertThat(confirm).as("the confirmation").hasStatusOk();
		List<String> recoveryCodes = LoginRequests.recoveryCodesOf(confirm);
		CLOCK.advance(TIME_STEP);

		List<MvcTestResult> others = List.of(LoginRequests.me(mvc, sessionJwt),
				confirmWithTheCodeOfTheApp(sessionJwt, totpSecret),
				LoginRequests.totpSetup(mvc, sessionJwt));

		for (MvcTestResult other : others) {
			String body = LoginRequests.bodyOf(other);
			assertThat(recoveryCodes).as("the recovery codes in the response %s", body)
				.noneSatisfy(code -> assertThat(body).containsPattern(TotpFixture.asAWholeNumber(code)));
		}
	}

	@Test
	void confirmGivesBadRequestAndKeepsTheSetupWhenTheBodyIsNotJson() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		setup(sessionJwt);
		SecretReference setupSecret = totpOf("judy").secret();

		MvcTestResult confirm = LoginRequests.totpConfirmWithBody(mvc, sessionJwt, "code=123456");

		LoginRequests.assertProblem(confirm, HttpStatus.BAD_REQUEST, "bad-request");
		assertThat(confirm).bodyJson().extractingPath("$.detail")
			.isEqualTo(AuthError.BAD_TOTP_REQUEST.problem().getDetail());
		assertThat(confirm).bodyJson().doesNotHavePath("$.recoveryCodes");
		UserDocument.Totp totp = totpOf("judy");
		assertThat(totp.state()).isEqualTo(UserDocument.TotpState.SETUP);
		assertThat(totp.secret()).isEqualTo(setupSecret);
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsExactly(setupSecret.id());
	}

	@Test
	void confirmGivesBadRequestAndKeepsTheSetupWhenTheBodyHasNoCode() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		setup(sessionJwt);
		SecretReference setupSecret = totpOf("judy").secret();

		MvcTestResult confirm = LoginRequests.totpConfirmWithBody(mvc, sessionJwt, "{}");

		LoginRequests.assertProblem(confirm, HttpStatus.BAD_REQUEST, "bad-request");
		assertThat(confirm).bodyJson().extractingPath("$.detail")
			.isEqualTo(AuthError.BAD_TOTP_REQUEST.problem().getDetail());
		assertThat(confirm).bodyJson().doesNotHavePath("$.recoveryCodes");
		UserDocument.Totp totp = totpOf("judy");
		assertThat(totp.state()).isEqualTo(UserDocument.TotpState.SETUP);
		assertThat(totp.secret()).isEqualTo(setupSecret);
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsExactly(setupSecret.id());
	}

	@Test
	void confirmGivesBadRequestAndKeepsTheSetupWhenTheCodeIsLongerThan256Characters() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		setup(sessionJwt);
		SecretReference setupSecret = totpOf("judy").secret();

		MvcTestResult confirm = LoginRequests.totpConfirm(mvc, sessionJwt, "7".repeat(MAX_CODE_LENGTH + 1));

		LoginRequests.assertProblem(confirm, HttpStatus.BAD_REQUEST, "bad-request");
		assertThat(confirm).bodyJson().extractingPath("$.detail")
			.isEqualTo(AuthError.BAD_TOTP_REQUEST.problem().getDetail());
		assertThat(confirm).bodyJson().doesNotHavePath("$.recoveryCodes");
		UserDocument.Totp totp = totpOf("judy");
		assertThat(totp.state()).isEqualTo(UserDocument.TotpState.SETUP);
		assertThat(totp.secret()).isEqualTo(setupSecret);
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsExactly(setupSecret.id());
	}

	@Test
	void confirmGivesInvalidTotpCodeAndKeepsTheSetupWhenTheCodeHas256Characters() {
		String sessionJwt = sessionJwtOfANewUser("judy", "Judy-Password-1");
		setup(sessionJwt);
		SecretReference setupSecret = totpOf("judy").secret();

		MvcTestResult confirm = LoginRequests.totpConfirm(mvc, sessionJwt, "7".repeat(MAX_CODE_LENGTH));

		LoginRequests.assertProblem(confirm, HttpStatus.BAD_REQUEST, "invalid-totp-code");
		assertThat(confirm).bodyJson().doesNotHavePath("$.recoveryCodes");
		UserDocument.Totp totp = totpOf("judy");
		assertThat(totp.state()).isEqualTo(UserDocument.TotpState.SETUP);
		assertThat(totp.secret()).isEqualTo(setupSecret);
		assertThat(tenantSecretIds()).as("the secrets of the tenant").containsExactly(setupSecret.id());
	}

	@Test
	void confirmChangesNoTotpDataOfAnotherUserWhenAUserConfirmsTheSetup() {
		String judy = sessionJwtOfANewUser("judy", "Judy-Password-1");
		String mallory = sessionJwtOfANewUser("mallory", "Mallory-Password-1");
		String totpSecret = LoginRequests.totpSecretOf(setup(judy));
		setup(mallory);
		SecretReference secretOfMallory = totpOf("mallory").secret();

		MvcTestResult confirm = confirmWithTheCodeOfTheApp(judy, totpSecret);

		assertThat(confirm).hasStatusOk();
		UserDocument.Totp totpOfMallory = totpOf("mallory");
		assertThat(totpOfMallory.state()).isEqualTo(UserDocument.TotpState.SETUP);
		assertThat(totpOfMallory.secret()).isEqualTo(secretOfMallory);
		assertThat(totpOnOf(mallory)).as("TOTP of the other user").isFalse();
	}

	@Test
	void confirmGivesStatus401WhenTheRequestHasNoToken() {
		MvcTestResult confirm = mvc.post().uri(LoginRequests.TOTP_CONFIRM_PATH).contentType(MediaType.APPLICATION_JSON)
			.content(LoginRequests.totpConfirmBody("123456")).exchange();

		assertThat(confirm).hasStatus(HttpStatus.UNAUTHORIZED).headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(confirm).bodyText().isEmpty();
	}

	private String sessionJwtOfANewUser(String username, String password) {
		UserFixture.aUser(username, password).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of %s", username).hasStatusOk();
		return LoginRequests.sessionJwtOf(login);
	}

	/** The confirmation with the TOTP code that the authenticator app shows at the time of the test clock. */
	private MvcTestResult confirmWithTheCodeOfTheApp(String sessionJwt, String totpSecret) {
		return LoginRequests.totpConfirm(mvc, sessionJwt, TotpFixture.code(totpSecret, CLOCK.instant()));
	}

	private MvcTestResult setup(String sessionJwt) {
		MvcTestResult setup = LoginRequests.totpSetup(mvc, sessionJwt);
		assertThat(setup).as("the TOTP setup").hasStatusOk();
		return setup;
	}

	/** The field {@code totpOn} of the current user of the session JWT. */
	private boolean totpOnOf(String sessionJwt) {
		MvcTestResult me = LoginRequests.me(mvc, sessionJwt);
		assertThat(me).as("the current user").hasStatusOk();
		return LoginRequests.totpOnOf(me);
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

	private Document rawUser(String username) {
		Document user = mongo.getCollection(USERS).find(new Document("username", username)).first();
		assertThat(user).as("the stored user %s", username).isNotNull();
		return user;
	}

	/** Each value in the TOTP data of the user document, as text, at each depth. */
	private Set<String> textsOfTheTotpData(String username) {
		Set<String> texts = new HashSet<>();
		valuesOfTheTotpData(username).forEach(value -> texts.add(String.valueOf(value)));
		return texts;
	}

	/** Each whole number in the TOTP data of the user document, at each depth; a text or a date is not a number. */
	private Set<Long> numbersOfTheTotpData(String username) {
		Set<Long> numbers = new HashSet<>();
		valuesOfTheTotpData(username).stream().filter(value -> value instanceof Integer || value instanceof Long)
			.forEach(value -> numbers.add(((Number) value).longValue()));
		return numbers;
	}

	/** Each value in the TOTP data of the user document that is not a document or a list, at each depth. */
	private List<Object> valuesOfTheTotpData(String username) {
		Object totp = rawUser(username).get("totp");
		assertThat(totp).as("the TOTP data of the user %s", username).isNotNull();
		List<Object> values = new ArrayList<>();
		collectValues(totp, values);
		return values;
	}

	private static void collectValues(Object value, List<Object> values) {
		if (value instanceof Map<?, ?> map) {
			map.values().forEach(item -> collectValues(item, values));
		}
		else if (value instanceof Collection<?> items) {
			items.forEach(item -> collectValues(item, values));
		}
		else if (value != null) {
			values.add(value);
		}
	}

	private byte[] plaintextOf(SecretReference reference) {
		return TenantTasks.call(tenantRunner, TenantId.SELF_HOST, () -> secrets.read(reference));
	}

	private List<String> tenantSecretIds() {
		return mongo.getCollection(TENANT_SECRETS).find().map(secret -> String.valueOf(secret.get("_id")))
			.into(new ArrayList<>());
	}

}
