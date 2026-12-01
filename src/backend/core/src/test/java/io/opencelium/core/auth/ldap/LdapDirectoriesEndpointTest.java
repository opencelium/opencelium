package io.opencelium.core.auth.ldap;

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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.SettingsRequests;

import static io.opencelium.core.testsupport.SettingsRequests.field;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * An admin of a self-host installation saves and reads the LDAP configuration through the settings API. Each response
 * shows the mask in place of the bind password, the plain-LDAP option is off and the timeout is 5 seconds when a
 * change does not give them. The installation has 1 LDAP configuration or none. Core refuses a server URL without
 * {@code ldap} or {@code ldaps}, a server URL with {@code ldap} without the plain-LDAP option, a list with
 * {@code ldap} and {@code ldaps}, a timeout outside 1 to 30 seconds, and the mask as a bind password.
 * <p>
 * An LDAP configuration without a bind password keeps the stored bind password while each of its server URLs is a
 * stored server URL: a change can remove a server URL or give the server URLs in another order. A change with a new
 * server URL must give the bind password again. The secrets collection keeps only the bind password of the saved LDAP
 * configuration, and the plaintext of a bind password is in no other place.
 * <p>
 * While a server URL with {@code ldap} exists, each save writes a warning to the application log.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LdapDirectoriesEndpointTest {

	private static final String KEY = "ldap.directories";

	private static final String LDAPS_URL = "ldaps://dir1.example.com:636";

	private static final String SECOND_LDAPS_URL = "ldaps://dir2.example.com:636";

	private static final String THIRD_LDAPS_URL = "ldaps://dir3.example.com:636";

	private static final String LDAP_URL = "ldap://dir1.example.com:389";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LdapDirectoriesEndpointTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final String bindPassword = newBindPassword();

	@BeforeEach
	void removeTheSettingsOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
	}

	@Test
	void patchMasksTheBindPasswordWhenAnAdminSavesTheLdapConfiguration() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), bindPassword));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(field(KEY, "value")).asArray().hasSize(1);
		assertThat(change).bodyJson().extractingPath(item("id")).isEqualTo("corp");
		assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(LDAPS_URL, SECOND_LDAPS_URL);
		assertThat(change).bodyJson().extractingPath(item("bind-dn")).isEqualTo("cn=reader,dc=example,dc=com");
		assertThat(change).bodyJson().extractingPath(item("bind-password")).isEqualTo("****");
		assertThat(change).bodyJson().extractingPath(item("user-search-base")).isEqualTo("ou=people,dc=example,dc=com");
		assertThat(change).bodyJson().extractingPath(item("user-search-filter")).isEqualTo("(uid={0})");
		assertThat(change).bodyJson().extractingPath(item("username-attribute")).isEqualTo("uid");
		assertThat(change).bodyJson().extractingPath(item("email-attribute")).isEqualTo("mail");
		assertThat(change).bodyJson().extractingPath(field(KEY, "default")).isEqualTo(false);
		assertThat(change).bodyText().doesNotContain(bindPassword);
	}

	@Test
	void getMasksTheBindPasswordWhenTheLdapConfigurationIsSaved() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), bindPassword)))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult read = SettingsRequests.read(mvc, admin);

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(LDAPS_URL, SECOND_LDAPS_URL);
		assertThat(read).bodyJson().extractingPath(item("bind-password")).isEqualTo("****");
		assertThat(read).bodyText().doesNotContain(bindPassword).doesNotContain(secretId);
	}

	@Test
	void patchGivesTheDefaultTimeoutAndTurnsThePlainLdapOptionOffWhenTheConfigurationDoesNotGiveThem() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = save(admin, directory(List.of(LDAPS_URL), bindPassword));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("timeout-seconds")).isEqualTo(5);
		assertThat(change).bodyJson().extractingPath(item("plain-ldap")).isEqualTo(false);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(item("timeout-seconds")).isEqualTo(5);
		assertThat(read).bodyJson().extractingPath(item("plain-ldap")).isEqualTo(false);
	}

	@Test
	void patchKeepsTheTimeoutWhenItIsFrom1To30Seconds() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		for (int timeout : new int[] { 1, 30 }) {
			MvcTestResult change = save(admin, with(directory(List.of(LDAPS_URL), newBindPassword()),
					"timeout-seconds", timeout));

			assertThat(change).as("the save with the timeout %d", timeout).hasStatusOk();
			assertThat(change).bodyJson().extractingPath(item("timeout-seconds")).isEqualTo(timeout);
			assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(item("timeout-seconds"))
				.isEqualTo(timeout);
		}
	}

	@Test
	void patchGivesInvalidSettingsWhenTheTimeoutIsOutsideTheRange() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		for (Object timeout : new Object[] { 0, 31, -5, 5.5, "5" }) {
			MvcTestResult change = save(admin, with(directory(List.of(LDAPS_URL), bindPassword), "timeout-seconds",
					timeout));

			assertInvalidValue(change);
		}
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void getShowsNoLdapConfigurationWhenNoneIsSaved() {
		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(field(KEY, "value")).asArray().isEmpty();
		assertThat(read).bodyJson().extractingPath(field(KEY, "default")).isEqualTo(true);
	}

	@Test
	void patchGivesInvalidSettingsWhenTheChangeHasTwoLdapConfigurations() {
		Map<String, Object> second = directory(List.of(SECOND_LDAPS_URL), newBindPassword());
		second.put("id", "corp2");

		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				directory(List.of(LDAPS_URL), bindPassword), second);

		assertInvalidValue(change);
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchDeletesTheBindPasswordWhenTheChangeHasNoLdapConfiguration() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, directory(List.of(LDAPS_URL), bindPassword))).as("the save of the LDAP configuration")
			.hasStatusOk();

		MvcTestResult change = save(admin);

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(field(KEY, "value")).asArray().isEmpty();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchGivesInvalidSettingsWhenAServerUrlHasAnotherSchemeOrNone() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		for (String url : new String[] { "https://dir1.example.com", "dir1.example.com:636" }) {
			MvcTestResult change = save(admin, directory(List.of(url), bindPassword));

			assertInvalidValue(change);
			assertThat(change).bodyText().doesNotContain(bindPassword);
		}
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchGivesInvalidSettingsWhenTheConfigurationHasNoServerUrl() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				directory(List.of(), bindPassword));

		assertInvalidValue(change);
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@Test
	void patchGivesInvalidSettingsWhenAServerUrlHasLdapAndThePlainLdapOptionIsOff() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		assertInvalidValue(save(admin, directory(List.of(LDAP_URL), bindPassword)));
		assertInvalidValue(save(admin, with(directory(List.of(LDAP_URL), bindPassword), "plain-ldap", false)));
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchKeepsAnLdapServerUrlWhenThePlainLdapOptionIsOn() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = save(admin, plainLdap(directory(List.of(LDAP_URL), bindPassword)));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray().containsExactly(LDAP_URL);
		assertThat(change).bodyJson().extractingPath(item("plain-ldap")).isEqualTo(true);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(item("server-urls")).asArray().containsExactly(LDAP_URL);
		assertThat(read).bodyJson().extractingPath(item("plain-ldap")).isEqualTo(true);
	}

	@Test
	void patchGivesInvalidSettingsWhenTheServerUrlsHaveLdapAndLdaps() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				plainLdap(directory(List.of(LDAP_URL, SECOND_LDAPS_URL), bindPassword)));

		assertInvalidValue(change);
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchWritesTheWarningToTheApplicationLogAtEachSaveWhenAServerUrlHasLdap(CapturedOutput output) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		assertThat(save(admin, plainLdap(directory(List.of(LDAP_URL), bindPassword)))).as("the first save")
			.hasStatusOk();
		assertThat(warningLines(output)).as("the warnings after the first save").hasSize(1);
		assertThat(save(admin, plainLdap(directory(List.of(LDAP_URL), null)))).as("the second save").hasStatusOk();

		assertThat(warningLines(output)).as("the warnings after the second save").hasSize(2)
			.allSatisfy(line -> assertThat(line).contains(" WARN "));
		assertThat(output.getAll()).doesNotContain(bindPassword);
	}

	@Test
	void patchWritesNoWarningWhenEachServerUrlHasLdaps(CapturedOutput output) {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				plainLdap(directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), bindPassword)));

		assertThat(change).hasStatusOk();
		assertThat(warningLines(output)).isEmpty();
	}

	@Test
	void patchGivesInvalidSettingsWhenANewConfigurationHasNoBindPassword() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				directory(List.of(LDAPS_URL), null));

		assertInvalidValue(change);
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
	}

	@Test
	void patchGivesInvalidSettingsWhenTheBindPasswordIsTheMask() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, directory(List.of(LDAPS_URL), bindPassword))).as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, directory(List.of(LDAPS_URL), "****"));

		assertInvalidValue(change);
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
		assertThat(storedSecretId()).isEqualTo(secretId);
	}

	@Test
	void patchKeepsTheBindPasswordWhenTheConfigurationHasNoBindPasswordAndTheSameServerUrls() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), bindPassword)))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, with(directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), null),
				"user-search-base", "ou=staff,dc=example,dc=com"));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("user-search-base")).isEqualTo("ou=staff,dc=example,dc=com");
		assertThat(change).bodyJson().extractingPath(item("bind-password")).isEqualTo("****");
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
		assertThat(storedSecretId()).isEqualTo(secretId);
	}

	@Test
	void patchKeepsTheBindPasswordWhenTheConfigurationRemovesAServerUrlWithoutABindPassword() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), bindPassword)))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, directory(List.of(SECOND_LDAPS_URL), null));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray().containsExactly(SECOND_LDAPS_URL);
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
		assertThat(storedSecretId()).isEqualTo(secretId);
	}

	@Test
	void patchKeepsTheBindPasswordAndTheNewOrderWhenTheConfigurationGivesTheServerUrlsInAnotherOrder() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), bindPassword)))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, directory(List.of(SECOND_LDAPS_URL, LDAPS_URL), null));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(SECOND_LDAPS_URL, LDAPS_URL);
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(SECOND_LDAPS_URL, LDAPS_URL);
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
		assertThat(storedSecretId()).isEqualTo(secretId);
	}

	@Test
	void patchGivesInvalidSettingsWhenTheConfigurationAddsAServerUrlWithoutABindPassword() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), bindPassword)))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, directory(List.of(LDAPS_URL, SECOND_LDAPS_URL, THIRD_LDAPS_URL), null));

		assertInvalidValue(change);
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(LDAPS_URL, SECOND_LDAPS_URL);
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
	}

	@Test
	void patchGivesInvalidSettingsWhenTheConfigurationReplacesAServerUrlWithoutABindPassword() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), bindPassword)))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, directory(List.of(LDAPS_URL, THIRD_LDAPS_URL), null));

		assertInvalidValue(change);
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(LDAPS_URL, SECOND_LDAPS_URL);
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
	}

	@Test
	void patchKeepsANewServerUrlAndDeletesTheReplacedBindPasswordWhenTheConfigurationGivesTheBindPasswordAgain() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, directory(List.of(LDAPS_URL, SECOND_LDAPS_URL), bindPassword)))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String replacedId = theOnlySecretId();

		MvcTestResult change = save(admin,
				directory(List.of(LDAPS_URL, SECOND_LDAPS_URL, THIRD_LDAPS_URL), newBindPassword()));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(LDAPS_URL, SECOND_LDAPS_URL, THIRD_LDAPS_URL);
		String newId = theOnlySecretId();
		assertThat(newId).isNotEqualTo(replacedId);
		assertThat(storedSecretId()).isEqualTo(newId);
	}

	@Test
	void patchKeepsTheBindPasswordOnlyAsASecretOfTheInstallationWhenAnAdminSavesTheLdapConfiguration(
			CapturedOutput output) {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				directory(List.of(LDAPS_URL), bindPassword));

		assertThat(change).hasStatusOk();
		String secretId = theOnlySecretId();
		assertThat(storedDirectories()).singleElement()
			.satisfies(directory -> assertThat(directory.get("bind-password", Document.class))
				.isEqualTo(new Document("owner", "system").append("id", secretId)));
		for (String collection : mongo.getCollectionNames()) {
			for (Document document : mongo.getCollection(collection).find()) {
				assertNoBindPassword(document, collection);
			}
		}
		assertThat(output.getAll()).doesNotContain(bindPassword);
	}

	/** A change of the LDAP configuration with the items, as the HTTP client sends it. */
	@SafeVarargs
	private MvcTestResult save(String sessionJwt, Map<String, Object>... directories) {
		return SettingsRequests.change(mvc, sessionJwt, JSON.writeValueAsString(Map.of(KEY, List.of(directories))));
	}

	/**
	 * An LDAP configuration of a change without the plain-LDAP option and without the timeout; without a bind password
	 * when it is null.
	 */
	private static Map<String, Object> directory(List<String> serverUrls, String bindPassword) {
		Map<String, Object> directory = new LinkedHashMap<>();
		directory.put("id", "corp");
		directory.put("server-urls", serverUrls);
		directory.put("bind-dn", "cn=reader,dc=example,dc=com");
		if (bindPassword != null) {
			directory.put("bind-password", bindPassword);
		}
		directory.put("user-search-base", "ou=people,dc=example,dc=com");
		directory.put("user-search-filter", "(uid={0})");
		directory.put("username-attribute", "uid");
		directory.put("email-attribute", "mail");
		return directory;
	}

	private static Map<String, Object> plainLdap(Map<String, Object> directory) {
		return with(directory, "plain-ldap", true);
	}

	private static Map<String, Object> with(Map<String, Object> directory, String field, Object value) {
		directory.put(field, value);
		return directory;
	}

	/** A new random bind password, so that the plaintext of each case is unique and fixed nowhere in the code. */
	private static String newBindPassword() {
		return UUID.randomUUID().toString();
	}

	/** The JSON path of a field of the LDAP configuration in a response of the settings API. */
	private static String item(String field) {
		return field(KEY, "value[0]['" + field + "']");
	}

	/** The lines of the output that hold the warning of a server URL with {@code ldap}. */
	private static List<String> warningLines(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains(LdapDirectories.PLAIN_LDAP_WARNING)).toList();
	}

	/** The error {@code invalid-settings} with 1 incorrect setting key, the LDAP configuration with a wrong value. */
	private static void assertInvalidValue(MvcTestResult change) {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo(KEY);
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo("invalid-value");
	}

	/** The ID of the 1 secret of the secrets collection; the assertion fails when the collection has another number. */
	private String theOnlySecretId() {
		assertThat(mongo.getCollection("secrets").countDocuments()).as("the number of secrets").isOne();
		return mongo.getCollection("secrets").find().first().getString("_id");
	}

	/** The LDAP configurations in the settings document, in the field of the setting key. */
	private List<Document> storedDirectories() {
		Document installation = mongo.getCollection("settings").find(new Document("_id", "installation")).first();
		assertThat(installation).as("the settings document").isNotNull();
		Document ldap = installation.get("ldap", Document.class);
		assertThat(ldap).as("the field of the setting key").isNotNull();
		return ldap.getList("directories", Document.class);
	}

	/** The secret ID of the secret reference of the stored LDAP configuration. */
	private String storedSecretId() {
		return storedDirectories().getFirst().get("bind-password", Document.class).getString("id");
	}

	/** Each value of the document, also inside a subdocument, a list or as bytes, does not hold the bind password. */
	private void assertNoBindPassword(Object value, String place) {
		if (value instanceof Document document) {
			document.forEach((key, field) -> assertNoBindPassword(field, place + "." + key));
		}
		else if (value instanceof List<?> list) {
			list.forEach(item -> assertNoBindPassword(item, place));
		}
		else if (value instanceof String text) {
			assertThat(text).as(place).doesNotContain(bindPassword);
		}
		else if (value instanceof Binary binary) {
			assertThat(Bytes.contains(binary.getData(), bindPassword.getBytes(StandardCharsets.UTF_8))).as(place)
				.isFalse();
		}
	}

}
