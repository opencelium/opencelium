package io.opencelium.core.settings;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.bson.types.Binary;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.execution.testsupport.fixture.TestCa;

import static io.opencelium.core.testsupport.SettingsRequests.valuePath;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * An admin of a self-host installation reads and changes the settings of the installation through the settings API,
 * and each setting without a value in the database has its default. A change with an incorrect setting key or value
 * changes nothing. An OpenCelium user without the admin role gets {@code access-denied}, and a request without a
 * session JWT gets the status code 401 and no body. The limit of the wrong codes of the TOTP block,
 * {@code totp.max-wrong-codes}, is a setting of the installation: 1 to 10, with the default 5.
 * <p>
 * The templates give 1 template of each list setting in the object of its setting group, as a read does: the maximum
 * number of items of the list, and the fields of 1 item. The maximum is 5 for the LDAP configurations, and
 * {@code null} for the OIDC providers, whose list has no maximum. Each field of the item is 1 JSON object with its
 * default and its example, in the order of the fields of a read. A secret field has no example. A setting group
 * without a list setting is not in the templates. The templates need the admin role too.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class SettingsEndpointTest {

	private static final String PASSWORD = "Br0ker-Pass-7731";

	private static final String CA_CERTIFICATE = "broker.ca-certificate";

	/** The limit of the wrong codes of the TOTP block: 1 to 10, with the default 5. */
	private static final String TOTP_LIMIT = "totp.max-wrong-codes";

	/** The fields of an item of the LDAP configuration, in the order of a read. */
	private static final List<String> LDAP_FIELDS = List.of("id", "server-urls", "bind-dn", "bind-password",
			"user-search-base", "user-search-filter", "username-attribute", "email-attribute", "plain-ldap",
			"timeout-seconds", "group-search-base", "group-search-filter", "role-map");

	/** The fields of an OIDC provider, in the order of a read. */
	private static final List<String> OIDC_FIELDS = List.of("id", "display-name", "issuer-url", "client-id",
			"client-secret", "email-link", "group-claim", "role-map");

	/** The JSON parser of the templates; it keeps the order of the fields of an object. */
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private static final TypeReference<Map<String, Map<String, Template>>> TEMPLATES = new TypeReference<>() {
	};

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, SettingsEndpointTest.class, () -> dataDir);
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
	void removeTheSettingsOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
	}

	@Test
	void getGivesTheDefaultOfEachSettingWhenTheDatabaseHasNoValue() {
		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(valuePath("broker.host")).isNull();
		assertThat(read).bodyJson().extractingPath(valuePath("broker.port")).isNull();
		assertThat(read).bodyJson().extractingPath(valuePath("broker.tls")).isEqualTo(true);
		assertThat(read).bodyJson().extractingPath(valuePath("broker.ca-certificate")).isNull();
		assertThat(read).bodyJson().extractingPath(valuePath("broker.virtual-host")).isEqualTo("/");
		assertThat(read).bodyJson().extractingPath(valuePath("broker.username")).isNull();
	}

	@Test
	void getGivesEachSettingAsAPlainValueInTheObjectOfItsGroup() {
		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath("$").asMap().containsKeys("broker", "invokers", "ldap", "oidc",
				"runs", "totp", "workflows");
		assertThat(read).bodyJson().extractingPath("$.broker").asMap().containsOnlyKeys("ca-certificate", "host",
				"password", "port", "tls", "username", "virtual-host");
		assertThat(read).bodyJson().extractingPath("$.broker").asMap().containsEntry("host", null);
		assertThat(read).bodyJson().extractingPath("$.runs").asMap().containsOnlyKeys("max-crashes",
				"max-downtime-hours", "max-duration-hours", "max-expression-memory-mb", "max-expression-seconds",
				"max-full-logs",
				"max-job-message-size-mb", "max-pages", "max-parallel", "max-parallel-per-tenant",
				"max-path-memory-mb", "max-path-seconds", "max-response-size-mb", "max-script-memory-mb",
				"max-script-seconds", "max-wait-minutes", "max-waiting", "max-waiting-per-workflow");
		assertThat(read).bodyJson().extractingPath("$.workflows").asMap()
			.containsOnlyKeys("schedules-paused", "time-zone")
			.containsEntry("schedules-paused", false);
		assertThat(read).bodyText().doesNotContain("broker.");
	}

	@Test
	void getGivesTheDatabaseValueWhenTheDatabaseHasOne() {
		mongo.getCollection("settings").insertOne(new Document("_id", "installation").append("broker",
				new Document("port", 5673).append("virtual-host", "/oc")));

		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(valuePath("broker.port")).isEqualTo(5673);
		assertThat(read).bodyJson().extractingPath(valuePath("broker.virtual-host")).isEqualTo("/oc");
	}

	@Test
	void getKeepsTheSettingsCollectionEmptyWhenAnAdminReadsTheSettings() {
		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@Test
	void getGivesAccessDeniedWhenTheUserHasNoAdminRole() {
		UserFixture.aUser("bob", "Bob-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, "bob", "Bob-Password-1");
		assertThat(login).as("the login of a user without a role").hasStatusOk();

		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOf(login));

		LoginRequests.assertProblem(read, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(read).bodyJson().extractingPath("$.instance").isEqualTo(SettingsRequests.PATH);
		assertThat(read).bodyText().doesNotContain("broker");
	}

	@Test
	void patchGivesTheNewValueWhenTheValueIsValid() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = SettingsRequests.change(mvc, admin,
				"{\"broker\": {\"host\": \"rabbit.internal\", \"port\": 5673}}");

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath("broker.host")).isEqualTo("rabbit.internal");
		assertThat(change).bodyJson().extractingPath(valuePath("broker.port")).isEqualTo(5673);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(valuePath("broker.port")).isEqualTo(5673);
	}

	@Test
	void patchKeepsTheOtherSettingsOfTheGroupWhenTheChangeGivesOneSettingOfIt() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, "{\"broker\": {\"host\": \"rabbit.internal\", \"port\": 5673}}"))
			.as("the change before the request").hasStatusOk();

		MvcTestResult change = SettingsRequests.change(mvc, admin, "{\"broker\": {\"port\": 5674}}");

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath("broker.host")).isEqualTo("rabbit.internal");
		assertThat(change).bodyJson().extractingPath(valuePath("broker.port")).isEqualTo(5674);
		Document broker = mongo.getCollection("settings").find(new Document("_id", "installation")).first()
				.get("broker", Document.class);
		assertThat(broker).isEqualTo(new Document("host", "rabbit.internal").append("port", 5674));
	}

	@Test
	void patchGivesInvalidSettingsWithEachIncorrectKeyWhenAKeyIsUnknown() {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				"{\"broker\": {\"port\": \"abc\", \"vhost\": \"x\"}}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo("broker.port");
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(change).bodyJson().extractingPath("$.errors[1].key").isEqualTo("broker.vhost");
		assertThat(change).bodyJson().extractingPath("$.errors[1].problem").isEqualTo("unknown-key");
		assertThat(change).bodyText().doesNotContain("abc");
	}

	@Test
	void patchChangesNoSettingWhenOneOfTwoValuesIsNotValid() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = SettingsRequests.change(mvc, admin,
				"{\"broker\": {\"host\": \"rabbit.internal\", \"port\": 0}}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(valuePath("broker.host")).isNull();
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "null", "5673", "[]", "\"x\"" })
	void patchGivesInvalidValueForTheGroupWhenTheGroupIsNotAJsonObject(String group) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, "{\"broker\": {\"port\": 5673}}"))
			.as("the change before the request").hasStatusOk();

		MvcTestResult change = SettingsRequests.change(mvc, admin, "{\"broker\": " + group + "}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo("broker");
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(change).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(valuePath("broker.port"))
			.isEqualTo(5673);
	}

	@Test
	void patchGivesUnknownKeyWhenAFieldOfTheBodyIsNotAGroup() {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				"{\"broker.port\": 5673, \"nothing\": {\"a\": 1}}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo("broker.port");
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("unknown-key");
		assertThat(change).bodyJson().extractingPath("$.errors[1].key").isEqualTo("nothing");
		assertThat(change).bodyJson().extractingPath("$.errors[1].problem").isEqualTo("unknown-key");
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@Test
	void patchGivesUnknownKeyWithTheSettingKeyWhenAGroupHasAnUnknownSetting() {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				"{\"broker\": {\"colour\": \"blue\"}}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo("broker.colour");
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("unknown-key");
	}

	@Test
	void patchNamesEachErrorAndChangesNothingWhenAGroupAndAValueOfAnotherGroupAreNotValid() {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				"{\"totp\": {\"max-wrong-codes\": 0}, \"broker\": null, \"invokers\": {\"max-size-mb\": 2}}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors").asArray().hasSize(2);
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo("broker");
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(change).bodyJson().extractingPath("$.errors[1].key").isEqualTo(TOTP_LIMIT);
		assertThat(change).bodyJson().extractingPath("$.errors[1].problem").isEqualTo("invalid-value");
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@Test
	void patchChangesNothingAndGivesEachSettingWhenTheBodyIsAnEmptyObject() {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), "{}");

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath("broker.port")).isNull();
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@Test
	void patchResetsTheSettingWhenTheValueIsNull() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin,
				"{\"broker\": {\"host\": \"rabbit.internal\", \"port\": 5673}}")).as("the change before the reset")
				.hasStatusOk();

		MvcTestResult reset = SettingsRequests.change(mvc, admin, MediaType.valueOf("application/merge-patch+json"),
				"{\"broker\": {\"port\": null}}");

		assertThat(reset).hasStatusOk();
		assertThat(reset).bodyJson().extractingPath(valuePath("broker.port")).isNull();
		assertThat(reset).bodyJson().extractingPath(valuePath("broker.host")).isEqualTo("rabbit.internal");
		Document broker = mongo.getCollection("settings").find(new Document("_id", "installation")).first()
				.get("broker", Document.class);
		assertThat(broker).isEqualTo(new Document("host", "rabbit.internal"));
	}

	/** The CA certificate is not a secret, so a read gives it back without the mask. */
	@Test
	void patchGivesTheCaCertificateBackAsItsTextWhenItIsAPemText(@TempDir Path directory) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String certificate = new TestCa(directory).certificate();

		MvcTestResult change = SettingsRequests.change(mvc, admin,
				SettingsRequests.changeBody(CA_CERTIFICATE, JSON.writeValueAsString(certificate)));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(CA_CERTIFICATE)).isEqualTo(certificate);
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(valuePath(CA_CERTIFICATE))
			.isEqualTo(certificate);
	}

	@Test
	void patchGivesInvalidSettingsWhenTheCaCertificateIsNoCertificate() {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				SettingsRequests.changeBody(CA_CERTIFICATE, "\"/etc/ssl/ca.pem\""));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo(CA_CERTIFICATE);
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@Test
	void patchGivesInvalidSettingsWhenTheUsernameHasALineFeed() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = SettingsRequests.change(mvc, admin, "{\"broker\": {\"username\": \"oc\\nadmin\"}}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo("broker.username");
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@Test
	void patchGivesBadRequestWhenTheBodyIsNotAJsonObject() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		LoginRequests.assertProblem(SettingsRequests.change(mvc, admin, "[\"broker.port\", 5673]"),
				HttpStatus.BAD_REQUEST, "bad-request");
		LoginRequests.assertProblem(SettingsRequests.change(mvc, admin, "broker.port=5673"), HttpStatus.BAD_REQUEST,
				"bad-request");
	}

	@Test
	void patchGivesAccessDeniedWhenTheUserHasNoAdminRole() {
		UserFixture.aUser("carol", "Carol-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, "carol", "Carol-Password-1");
		assertThat(login).as("the login of a user without a role").hasStatusOk();

		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOf(login),
				"{\"broker\": {\"host\": \"attacker.example\"}}");

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@Test
	void patchGivesAccessDeniedWhenAUserWithoutTheAdminRoleSendsABadBody() {
		UserFixture.aUser("dave", "Dave-Password-1").storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, "dave", "Dave-Password-1");
		assertThat(login).as("the login of a user without a role").hasStatusOk();

		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOf(login), "[1]");

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, "access-denied");
	}

	@Test
	void patchGivesBadRequestWhenTheBodyIsLongerThan64Kilobytes() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String longBody = "{\"broker\": {\"username\": \"" + "u".repeat(64 * 1024) + "\"}}";

		MvcTestResult change = SettingsRequests.change(mvc, admin, longBody);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "bad-request");
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@Test
	void patchShowsTheMaskWhenTheBrokerPasswordIsSet() {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				passwordBody(PASSWORD));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath("broker.password")).isEqualTo("****");
		assertThat(change).bodyText().doesNotContain(PASSWORD);
	}

	@Test
	void getShowsTheMaskWhenTheBrokerPasswordIsSet() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, passwordBody(PASSWORD))).as("the change of the password")
				.hasStatusOk();

		MvcTestResult read = SettingsRequests.read(mvc, admin);

		assertThat(read).bodyJson().extractingPath(valuePath("broker.password")).isEqualTo("****");
		assertThat(read).bodyText().doesNotContain(PASSWORD);
	}

	@Test
	void getShowsNullWhenTheBrokerPasswordIsNotSet() {
		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(valuePath("broker.password")).isNull();
	}

	@Test
	void patchDeletesTheCiphertextWhenTheBrokerPasswordIsReset() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, passwordBody(PASSWORD))).as("the change of the password")
				.hasStatusOk();

		MvcTestResult reset = SettingsRequests.change(mvc, admin, "{\"broker\": {\"password\": null}}");

		assertThat(reset).bodyJson().extractingPath(valuePath("broker.password")).isNull();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchDeletesTheReplacedCiphertextWhenTheBrokerPasswordChanges() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, passwordBody(PASSWORD))).as("the first password")
				.hasStatusOk();

		MvcTestResult change = SettingsRequests.change(mvc, admin, passwordBody("Another-Pass-2"));

		assertThat(change).hasStatusOk();
		assertThat(mongo.getCollection("secrets").countDocuments()).isOne();
		Document secret = mongo.getCollection("secrets").find().first();
		Document reference = mongo.getCollection("settings").find(new Document("_id", "installation")).first()
				.get("broker", Document.class).get("password", Document.class);
		assertThat(reference.getString("id")).isEqualTo(secret.getString("_id"));
	}

	@Test
	void patchWritesNoPlaintextToACollectionOrTheLogWhenTheBrokerPasswordIsSet(CapturedOutput output) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				passwordBody(PASSWORD));

		assertThat(change).hasStatusOk();
		assertThat(mongo.getCollection("secrets").countDocuments()).isOne();
		for (String collection : mongo.getCollectionNames()) {
			for (Document document : mongo.getCollection(collection).find()) {
				assertNoPassword(document, collection);
			}
		}
		assertThat(output.getAll()).doesNotContain(PASSWORD);
	}

	@Test
	void patchGivesInvalidSettingsWithoutThePasswordWhenThePasswordHasALineFeed() {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				"{\"broker\": {\"password\": \"Br0ker\\nPass\"}}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo("broker.password");
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(change).bodyText().doesNotContain("Br0ker");
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchGivesInvalidSettingsWhenThePasswordIsTheMask() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(SettingsRequests.change(mvc, admin, passwordBody(PASSWORD))).as("the change of the password")
				.hasStatusOk();
		String secretId = mongo.getCollection("secrets").find().first().getString("_id");

		MvcTestResult change = SettingsRequests.change(mvc, admin, passwordBody("****"));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo("broker.password");
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(mongo.getCollection("secrets").find().first().getString("_id")).as("the kept secret")
				.isEqualTo(secretId);
	}

	@Test
	void getGivesTheDefaultFiveOfTheLimitOfWrongTotpCodesWhenTheDatabaseHasNoValue() {
		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(valuePath(TOTP_LIMIT)).isEqualTo(5);
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 0, 11 })
	void patchGivesInvalidSettingsWhenTheLimitOfWrongTotpCodesIsOutsideOneToTen(int limit) {
		MvcTestResult change = SettingsRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				limitBody(limit));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo(TOTP_LIMIT);
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(ints = { 1, 10 })
	void patchGivesTheNewLimitOfWrongTotpCodesWhenTheValueIsOneToTen(int limit) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = SettingsRequests.change(mvc, admin, limitBody(limit));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(TOTP_LIMIT)).isEqualTo(limit);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(valuePath(TOTP_LIMIT)).isEqualTo(limit);
	}

	@Test
	void templatesGivesOneTemplateOfEachListSettingInTheObjectOfItsGroupWhenTheUserIsAnAdmin() {
		MvcTestResult templates = SettingsRequests.templates(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(templates).hasStatusOk();
		Map<String, Map<String, Template>> groups = templatesOf(templates);
		assertThat(groups).as("the groups with a list setting").containsOnlyKeys("ldap", "oidc", "proxy");
		assertThat(groups.get("ldap")).containsOnlyKeys("directories");
		assertThat(groups.get("oidc")).containsOnlyKeys("providers");
		assertThat(groups.get("proxy")).containsOnlyKeys("servers");
		assertThat(templates).bodyJson().extractingPath("$.ldap.directories").asMap()
			.containsOnlyKeys("max-items", "fields");
		assertThat(templates).bodyJson().extractingPath("$.oidc.providers").asMap()
			.containsOnlyKeys("max-items", "fields");
		assertThat(groups.get("ldap").get("directories").fields().keySet()).containsExactlyElementsOf(LDAP_FIELDS);
		assertThat(groups.get("oidc").get("providers").fields().keySet()).containsExactlyElementsOf(OIDC_FIELDS);
		assertThat(groups.get("ldap").get("directories").fields())
			.allSatisfy((name, field) -> assertThat(field).as("the field %s", name).containsOnlyKeys("default",
					"example"));
		assertThat(groups.get("oidc").get("providers").fields())
			.allSatisfy((name, field) -> assertThat(field).as("the field %s", name).containsOnlyKeys("default",
					"example"));
	}

	@Test
	void templatesGivesTheMaximumNumberOfItemsOfEachListSettingAndNullWhenTheListHasNoMaximum() {
		MvcTestResult templates = SettingsRequests.templates(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(templates).hasStatusOk();
		Map<String, Map<String, Template>> groups = templatesOf(templates);
		assertThat(groups.get("ldap").get("directories").maxItems()).as("the LDAP configurations").isEqualTo(5);
		assertThat(groups.get("oidc").get("providers").maxItems()).as("the OIDC providers").isNull();
	}

	@Test
	void templatesGivesTheDefaultOfEachFieldOrNullWhenTheFieldHasNoDefault() {
		MvcTestResult templates = SettingsRequests.templates(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(templates).hasStatusOk();
		Map<String, Map<String, Template>> groups = templatesOf(templates);
		Map<String, Object> ldapDefaults = withoutValues(LDAP_FIELDS);
		ldapDefaults.put("plain-ldap", false);
		ldapDefaults.put("timeout-seconds", 5);
		Map<String, Object> oidcDefaults = withoutValues(OIDC_FIELDS);
		oidcDefaults.put("email-link", false);
		assertThat(valuesOf(groups.get("ldap").get("directories").fields(), "default")).isEqualTo(ldapDefaults);
		assertThat(valuesOf(groups.get("oidc").get("providers").fields(), "default")).isEqualTo(oidcDefaults);
	}

	@Test
	void templatesGivesAnExampleForEachFieldAndNullWhenTheFieldIsASecret() {
		MvcTestResult templates = SettingsRequests.templates(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(templates).hasStatusOk();
		Map<String, Map<String, Template>> groups = templatesOf(templates);
		Map<String, Object> ldapExamples = valuesOf(groups.get("ldap").get("directories").fields(), "example");
		Map<String, Object> oidcExamples = valuesOf(groups.get("oidc").get("providers").fields(), "example");
		assertThat(ldapExamples).containsEntry("bind-password", null);
		assertThat(oidcExamples).containsEntry("client-secret", null);
		ldapExamples.remove("bind-password");
		oidcExamples.remove("client-secret");
		assertThat(ldapExamples).as("the examples of the fields that are not a secret").isNotEmpty()
			.doesNotContainValue(null);
		assertThat(oidcExamples).as("the examples of the fields that are not a secret").isNotEmpty()
			.doesNotContainValue(null);
	}

	@Test
	void templatesGivesAccessDeniedWhenTheUserHasNoAdminRole() {
		String password = "Pw-" + UUID.randomUUID();
		UserFixture.aUser("erin", password).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, "erin", password);
		assertThat(login).as("the login of a user without a role").hasStatusOk();

		MvcTestResult templates = SettingsRequests.templates(mvc, LoginRequests.sessionJwtOf(login));

		LoginRequests.assertProblem(templates, HttpStatus.FORBIDDEN, "access-denied");
		assertThat(templates).bodyJson().extractingPath("$.instance").isEqualTo(SettingsRequests.TEMPLATES_PATH);
		assertThat(templates).bodyText().doesNotContain("directories").doesNotContain("providers");
	}

	@Test
	void templatesGivesStatus401WithoutABodyWhenTheRequestHasNoToken() {
		MvcTestResult templates = mvc.get().uri(SettingsRequests.TEMPLATES_PATH).exchange();

		assertThat(templates).hasStatus(HttpStatus.UNAUTHORIZED).headers().hasHeaderSatisfying(
				HttpHeaders.WWW_AUTHENTICATE,
				values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(templates).bodyText().isEmpty();
	}

	@Test
	void getGivesStatus401WithoutABodyWhenTheRequestHasNoToken() {
		MvcTestResult read = mvc.get().uri(SettingsRequests.PATH).exchange();

		assertThat(read).hasStatus(HttpStatus.UNAUTHORIZED).headers().hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
				values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(read).bodyText().isEmpty();
	}

	/** The body of the templates: each setting group, and the template of each of its list settings. */
	private static Map<String, Map<String, Template>> templatesOf(MvcTestResult templates) {
		return JSON.readValue(LoginRequests.bodyOf(templates), TEMPLATES);
	}

	/** The value of 1 property of each field of a template, by the name of the field, in the order of the fields. */
	private static Map<String, Object> valuesOf(Map<String, Map<String, Object>> fields, String property) {
		Map<String, Object> values = new LinkedHashMap<>();
		fields.forEach((name, field) -> values.put(name, field.get(property)));
		return values;
	}

	/** Each name with the value {@code null}, in the order of the names. */
	private static Map<String, Object> withoutValues(List<String> names) {
		Map<String, Object> values = new LinkedHashMap<>();
		names.forEach(name -> values.put(name, null));
		return values;
	}

	private static String limitBody(int limit) {
		return SettingsRequests.changeBody(TOTP_LIMIT, String.valueOf(limit));
	}

	private static String passwordBody(String password) {
		return SettingsRequests.changeBody("broker.password", "\"" + password + "\"");
	}

	/** Each value of the document, also inside a subdocument, a list or as bytes, does not hold the password. */
	private static void assertNoPassword(Object value, String place) {
		if (value instanceof Document document) {
			document.forEach((key, field) -> assertNoPassword(field, place + "." + key));
		}
		else if (value instanceof List<?> list) {
			list.forEach(item -> assertNoPassword(item, place));
		}
		else if (value instanceof String text) {
			assertThat(text).as(place).doesNotContain(PASSWORD);
		}
		else if (value instanceof Binary binary) {
			assertThat(Bytes.contains(binary.getData(), PASSWORD.getBytes(StandardCharsets.UTF_8))).as(place).isFalse();
		}
	}

	/**
	 * The template of 1 list setting in the body of the templates.
	 *
	 * @param maxItems the maximum number of items of the list, or {@code null} when the list has no maximum
	 * @param fields   each field of 1 item with its default and its example, in the order of the fields
	 */
	private record Template(@JsonProperty("max-items") Integer maxItems, Map<String, Map<String, Object>> fields) {

	}

}
