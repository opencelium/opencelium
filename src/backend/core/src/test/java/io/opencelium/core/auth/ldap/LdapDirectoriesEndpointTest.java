package io.opencelium.core.auth.ldap;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import com.mongodb.client.model.ReplaceOptions;
import org.bson.Document;
import org.bson.types.Binary;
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
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory.Bind;
import io.opencelium.core.testsupport.fake.SilentLdapServer;

import static io.opencelium.core.testsupport.SettingsRequests.valuePath;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * An admin of a self-host installation saves and reads the LDAP configuration through the settings API. Each response
 * shows the mask in place of the bind password, the plain-LDAP option is off and the timeout is 5 seconds when a
 * change does not give them. The installation has 5 LDAP configurations or less, and no 2 of them have the same
 * directory ID. Core refuses a server URL without {@code ldap} or {@code ldaps}, a server URL with {@code ldap} without
 * the plain-LDAP option, a list with {@code ldap} and {@code ldaps}, a user search base that is not a DN, a user search
 * filter without {@code {0}}, a timeout outside 1 to 30 seconds, and the mask as a bind password.
 * <p>
 * An LDAP configuration without a bind password keeps the stored bind password while each of its server URLs is a
 * stored server URL: a change can remove a server URL or give the server URLs in another order. A change with a new
 * server URL must give the bind password again. The secrets collection keeps only the bind password of the saved LDAP
 * configuration, and the plaintext of a bind password is in no other place.
 * <p>
 * A save binds with the bind DN and the bind password of the change, also a kept bind password, at the server URLs of
 * the change in their order. A server that refuses the bind gives the problem {@code ldap-bind-refused}, and no server
 * URL that answers within the timeout of the change gives {@code no-ldap-server}; in the 2 cases core keeps the stored
 * LDAP configuration, no response and no log line shows the bind password or the bind DN, and the response shows no
 * server URL. A server that gives no answer moves the bind to the next server URL. The successful saves go to
 * in-memory LDAP directories with plain LDAP, because no LDAP server of a test has a certificate that the JVM trusts.
 * A change that the form refuses sends no bind.
 * <p>
 * While a server URL with {@code ldap} exists, each save writes a warning to the application log. A refused save
 * writes no warning.
 * <p>
 * An LDAP configuration can have role mapping: the group search base, the group search filter and a role map of 50
 * items or less, each with a group and a role. Core keeps them, and a read shows them. Core refuses a group search
 * base or filter alone, a group search base that is not a DN, a group search filter that is not a filter or has no
 * {@code {0}}, a role map without a group search and a group search without a role map, a group that is not a DN, a
 * role other than {@code ADMIN} or {@code MEMBER}, and a role map with more than 50 items. A group search base or a
 * group with a bad escape or a bad {@code #} value is no DN: it gets the same 400 response, and neither the response
 * nor the log shows it. A refused change keeps the stored LDAP configuration and sends no bind.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LdapDirectoriesEndpointTest {

	private static final String KEY = "ldap.directories";

	private static final String LDAPS_URL = "ldaps://dir1.example.com:636";

	private static final String SECOND_LDAPS_URL = "ldaps://dir2.example.com:636";

	private static final String LDAP_URL = "ldap://dir1.example.com:389";

	private static final String BIND_DN = "cn=reader," + FakeLdapDirectory.BASE_DN;

	private static final String GROUPS_DN = "ou=groups,dc=example,dc=com";

	private static final String MEMBER_FILTER = "(member={0})";

	private static final String ADMINS_DN = "cn=admins," + GROUPS_DN;

	private static final String STAFF_DN = "cn=staff," + GROUPS_DN;

	/** The timeout of the change in the case where the only server never answers, below the default of 5 seconds. */
	private static final int SHORT_TIMEOUT_SECONDS = 2;

	/** The timeout in the case where the second server must answer in this time, also on a busy computer. */
	private static final int TIMEOUT_FOR_AN_ANSWER_SECONDS = 3;

	/** The longest wait of a save at 1 server that never answers: a save with the default timeout waits longer. */
	private static final Duration SHORT_TIMEOUT_AND_A_MARGIN = Duration.ofMillis(4900);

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

	/** 3 LDAP directories that accept the bind DN and the bind password of the case. */
	private FakeLdapDirectory directory;

	private FakeLdapDirectory secondDirectory;

	private FakeLdapDirectory thirdDirectory;

	@BeforeEach
	void removeTheSettingsOfAnotherTest() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
	}

	@BeforeEach
	void startTheLdapDirectories() {
		directory = new FakeLdapDirectory(BIND_DN, bindPassword);
		secondDirectory = new FakeLdapDirectory(BIND_DN, bindPassword);
		thirdDirectory = new FakeLdapDirectory(BIND_DN, bindPassword);
	}

	@AfterEach
	void stopTheLdapDirectories() {
		directory.close();
		secondDirectory.close();
		thirdDirectory.close();
	}

	@Test
	void patchMasksTheBindPasswordWhenAnAdminSavesTheLdapConfiguration() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				plainLdap(directory(List.of(directory.url(), secondDirectory.url()), bindPassword)));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(KEY)).asArray().hasSize(1);
		assertThat(change).bodyJson().extractingPath(item("id")).isEqualTo("corp");
		assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(directory.url(), secondDirectory.url());
		assertThat(change).bodyJson().extractingPath(item("bind-dn")).isEqualTo(BIND_DN);
		assertThat(change).bodyJson().extractingPath(item("bind-password")).isEqualTo("****");
		assertThat(change).bodyJson().extractingPath(item("user-search-base")).isEqualTo("ou=people,dc=example,dc=com");
		assertThat(change).bodyJson().extractingPath(item("user-search-filter")).isEqualTo("(uid={0})");
		assertThat(change).bodyJson().extractingPath(item("username-attribute")).isEqualTo("uid");
		assertThat(change).bodyJson().extractingPath(item("email-attribute")).isEqualTo("mail");
		assertThat(change).bodyText().doesNotContain(bindPassword);
	}

	@Test
	void getMasksTheBindPasswordWhenTheLdapConfigurationIsSaved() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url(), secondDirectory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult read = SettingsRequests.read(mvc, admin);

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(directory.url(), secondDirectory.url());
		assertThat(read).bodyJson().extractingPath(item("bind-password")).isEqualTo("****");
		assertThat(read).bodyText().doesNotContain(bindPassword).doesNotContain(secretId);
	}

	@Test
	void patchGivesTheDefaultTimeoutWhenTheConfigurationDoesNotGiveIt() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = save(admin, plainLdap(directory(List.of(directory.url()), bindPassword)));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("timeout-seconds")).isEqualTo(5);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(item("timeout-seconds")).isEqualTo(5);
	}

	/**
	 * A save with {@code ldaps} needs an LDAP server with a certificate that the JVM trusts, and no test has one. A
	 * save with {@code ldap} needs the plain-LDAP option. Thus the stored LDAP configuration without the option is in
	 * the settings document before the read, in the form of a save.
	 */
	@Test
	void getTurnsThePlainLdapOptionOffAndGivesTheDefaultTimeoutWhenTheStoredConfigurationDoesNotGiveThem() {
		Document stored = new Document("id", "corp").append("server-urls", List.of(LDAPS_URL))
			.append("bind-dn", BIND_DN)
			.append("bind-password", new Document("owner", "system").append("id", UUID.randomUUID().toString()))
			.append("user-search-base", "ou=people,dc=example,dc=com")
			.append("user-search-filter", "(uid={0})")
			.append("username-attribute", "uid")
			.append("email-attribute", "mail");
		mongo.getCollection("settings").replaceOne(new Document("_id", "installation"),
				new Document("_id", "installation").append("ldap", new Document("directories", List.of(stored))),
				new ReplaceOptions().upsert(true));

		MvcTestResult read = SettingsRequests.read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc));

		assertThat(read).hasStatusOk();
		assertThat(read).bodyJson().extractingPath(item("server-urls")).asArray().containsExactly(LDAPS_URL);
		assertThat(read).bodyJson().extractingPath(item("plain-ldap")).isEqualTo(false);
		assertThat(read).bodyJson().extractingPath(item("timeout-seconds")).isEqualTo(5);
	}

	@Test
	void patchKeepsTheTimeoutWhenItIsFrom1To30Seconds() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		// Each server has the full timeout, so 1 answer that takes more than 1 second does not fail the save.
		List<String> serverUrls = List.of(directory.url(), secondDirectory.url(), thirdDirectory.url());

		for (int timeout : new int[] { 1, 30 }) {
			MvcTestResult change = save(admin, with(plainLdap(directory(serverUrls, bindPassword)), "timeout-seconds",
					timeout));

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
		assertThat(read).bodyJson().extractingPath(valuePath(KEY)).asArray().isEmpty();
	}

	/** 2 of the LDAP configurations use the same LDAP directory: only the directory ID must differ. */
	@Test
	void patchSavesFiveLdapConfigurationsInTheOrderOfTheChangeWhenEachBindIsAccepted() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), withId(directory, "corp"),
				withId(secondDirectory, "partners"), withId(thirdDirectory, "lab"), withId(directory, "sales"),
				withId(secondDirectory, "support"));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(KEY) + "[*]['id']").asArray()
			.containsExactly("corp", "partners", "lab", "sales", "support");
		assertThat(change).bodyJson().extractingPath(valuePath(KEY) + "[*]['bind-password']").asArray()
			.containsOnly("****");
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, true), Bind.of(BIND_DN, true));
		assertThat(secondDirectory.binds()).containsExactly(Bind.of(BIND_DN, true), Bind.of(BIND_DN, true));
		assertThat(thirdDirectory.binds()).containsExactly(Bind.of(BIND_DN, true));
		assertThat(mongo.getCollection("secrets").countDocuments()).as("the bind passwords").isEqualTo(5);
	}

	@Test
	void patchGivesInvalidSettingsAndSendsNoBindWhenTheChangeHasSixLdapConfigurations() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), withId(directory, "d1"),
				withId(directory, "d2"), withId(directory, "d3"), withId(directory, "d4"), withId(directory, "d5"),
				withId(directory, "d6"));

		assertInvalidValue(change);
		assertThat(directory.binds()).isEmpty();
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchGivesInvalidSettingsAndSendsNoBindWhenTwoLdapConfigurationsHaveTheSameDirectoryId() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), withId(directory, "corp"),
				withId(secondDirectory, "corp"));

		assertInvalidValue(change);
		assertThat(directory.binds()).isEmpty();
		assertThat(secondDirectory.binds()).isEmpty();
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchGivesLdapBindRefusedAndKeepsNothingWhenTheLdapServerOfTheSecondLdapConfigurationRefusesTheBind() {
		Map<String, Object> refused = plainLdap(directory(List.of(secondDirectory.url()), newBindPassword()));
		refused.put("id", "partners");

		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), withId(directory, "corp"),
				refused);

		assertBindRefused(change);
		assertThat(secondDirectory.binds()).containsExactly(Bind.of(BIND_DN, false));
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchDeletesTheBindPasswordWhenTheChangeHasNoLdapConfiguration() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();

		MvcTestResult change = save(admin);

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(valuePath(KEY)).asArray().isEmpty();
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

	/** A bad escape in the user search base, a form that the JDK refuses with another type of error than the others. */
	@Test
	void patchGivesInvalidSettingsAndSendsNoBindWhenTheUserSearchBaseIsNotADn() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				with(plainLdap(directory(List.of(directory.url()), bindPassword)), "user-search-base",
						"ou=pe\\zz," + FakeLdapDirectory.BASE_DN));

		assertInvalidValue(change);
		assertThat(directory.binds()).as("the binds of the refused save").isEmpty();
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchGivesInvalidSettingsAndSendsNoBindWhenTheUserSearchFilterHasNoUsernamePlaceholder() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				with(plainLdap(directory(List.of(directory.url()), bindPassword)), "user-search-filter",
						"(objectClass=person)"));

		assertInvalidValue(change);
		assertThat(directory.binds()).as("the binds of the refused save").isEmpty();
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
	}

	@Test
	void patchKeepsAnLdapServerUrlWhenThePlainLdapOptionIsOn() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = save(admin, plainLdap(directory(List.of(directory.url()), bindPassword)));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray().containsExactly(directory.url());
		assertThat(change).bodyJson().extractingPath(item("plain-ldap")).isEqualTo(true);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(item("server-urls")).asArray().containsExactly(directory.url());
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

		assertThat(save(admin, plainLdap(directory(List.of(directory.url()), bindPassword)))).as("the first save")
			.hasStatusOk();
		assertThat(warningLines(output)).as("the warnings after the first save").hasSize(1);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url()), null)))).as("the second save")
			.hasStatusOk();

		assertThat(warningLines(output)).as("the warnings after the second save").hasSize(2)
			.allSatisfy(line -> assertThat(line).contains(" WARN "));
		assertThat(output.getAll()).doesNotContain(bindPassword);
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
		assertThat(save(admin, plainLdap(directory(List.of(directory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, plainLdap(directory(List.of(directory.url()), "****")));

		assertInvalidValue(change);
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
		assertThat(storedSecretId()).isEqualTo(secretId);
	}

	@Test
	void patchKeepsTheBindPasswordWhenTheConfigurationHasNoBindPasswordAndTheSameServerUrls() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url(), secondDirectory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin,
				with(plainLdap(directory(List.of(directory.url(), secondDirectory.url()), null)), "user-search-base",
						"ou=staff,dc=example,dc=com"));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("user-search-base")).isEqualTo("ou=staff,dc=example,dc=com");
		assertThat(change).bodyJson().extractingPath(item("bind-password")).isEqualTo("****");
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
		assertThat(storedSecretId()).isEqualTo(secretId);
	}

	@Test
	void patchKeepsTheBindPasswordWhenTheConfigurationRemovesAServerUrlWithoutABindPassword() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url(), secondDirectory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, plainLdap(directory(List.of(secondDirectory.url()), null)));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(secondDirectory.url());
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
		assertThat(storedSecretId()).isEqualTo(secretId);
	}

	@Test
	void patchKeepsTheBindPasswordAndTheNewOrderWhenTheConfigurationGivesTheServerUrlsInAnotherOrder() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url(), secondDirectory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, plainLdap(directory(List.of(secondDirectory.url(), directory.url()), null)));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(secondDirectory.url(), directory.url());
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(secondDirectory.url(), directory.url());
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
		assertThat(storedSecretId()).isEqualTo(secretId);
	}

	@Test
	void patchGivesInvalidSettingsWhenTheConfigurationAddsAServerUrlWithoutABindPassword() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url(), secondDirectory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin,
				plainLdap(directory(List.of(directory.url(), secondDirectory.url(), thirdDirectory.url()), null)));

		assertInvalidValue(change);
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(directory.url(), secondDirectory.url());
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
	}

	@Test
	void patchGivesInvalidSettingsWhenTheConfigurationReplacesAServerUrlWithoutABindPassword() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url(), secondDirectory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, plainLdap(directory(List.of(directory.url(), thirdDirectory.url()), null)));

		assertInvalidValue(change);
		assertThat(SettingsRequests.read(mvc, admin)).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(directory.url(), secondDirectory.url());
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
	}

	@Test
	void patchKeepsANewServerUrlAndDeletesTheReplacedBindPasswordWhenTheConfigurationGivesTheBindPasswordAgain() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url(), secondDirectory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String replacedId = theOnlySecretId();

		// The LDAP directories accept only the bind password of the case, so the change gives it again.
		MvcTestResult change = save(admin, plainLdap(
				directory(List.of(directory.url(), secondDirectory.url(), thirdDirectory.url()), bindPassword)));

		assertThat(change).hasStatusOk();
		assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray()
			.containsExactly(directory.url(), secondDirectory.url(), thirdDirectory.url());
		String newId = theOnlySecretId();
		assertThat(newId).isNotEqualTo(replacedId);
		assertThat(storedSecretId()).isEqualTo(newId);
	}

	@Test
	void patchKeepsTheBindPasswordOnlyAsASecretOfTheInstallationWhenAnAdminSavesTheLdapConfiguration(
			CapturedOutput output) {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				plainLdap(directory(List.of(directory.url()), bindPassword)));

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

	@Test
	void patchBindsOnceWithTheBindDnOfTheChangeWhenAnAdminSavesTheLdapConfiguration() {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				plainLdap(directory(List.of(directory.url()), bindPassword)));

		assertThat(change).hasStatusOk();
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, true));
	}

	@Test
	void patchGivesLdapBindRefusedAndKeepsNothingWhenTheBindPasswordIsWrong(CapturedOutput output) {
		String wrongPassword = newBindPassword();

		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				plainLdap(directory(List.of(directory.url()), wrongPassword)));

		assertBindRefused(change);
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, false));
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(mongo.getCollection("secrets").countDocuments()).isZero();
		assertThat(change).bodyText().doesNotContain(wrongPassword);
		assertThat(output.getAll()).doesNotContain(wrongPassword);
	}

	@Test
	void patchGivesLdapBindRefusedAndLogsNoBindDnWhenTheBindDnIsUnknown(CapturedOutput output) {
		String unknownName = UUID.randomUUID().toString();
		String unknownDn = "cn=" + unknownName + "," + FakeLdapDirectory.BASE_DN;

		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				with(plainLdap(directory(List.of(directory.url()), bindPassword)), "bind-dn", unknownDn));

		assertBindRefused(change);
		assertThat(directory.binds()).containsExactly(Bind.of(unknownDn, false));
		assertThat(mongo.getCollection("settings").countDocuments()).isZero();
		assertThat(change).bodyText().doesNotContain(unknownName).doesNotContain(bindPassword);
		assertThat(output.getAll()).doesNotContain(unknownName).doesNotContain(bindPassword);
	}

	@Test
	void patchKeepsTheStoredConfigurationAndItsBindPasswordWhenTheLdapServerRefusesTheBind() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();

		MvcTestResult change = save(admin, with(plainLdap(directory(List.of(directory.url()), newBindPassword())),
				"user-search-base", "ou=staff,dc=example,dc=com"));

		assertBindRefused(change);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(item("user-search-base")).isEqualTo("ou=people,dc=example,dc=com");
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
		assertThat(storedSecretId()).isEqualTo(secretId);
	}

	@Test
	void patchGivesNoLdapServerWithinTheTimeoutOfTheChangeWhenTheServerNeverAnswers(CapturedOutput output) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		String secretId = theOnlySecretId();
		// The bind DN and the bind password of the change are new and random, so that their absence in the response
		// and in the log means something.
		String changedName = UUID.randomUUID().toString();
		String changedPassword = newBindPassword();

		try (SilentLdapServer silent = new SilentLdapServer()) {
			long start = System.nanoTime();
			MvcTestResult change = save(admin,
					with(with(plainLdap(directory(List.of(silent.ldapUrl()), changedPassword)), "timeout-seconds",
							SHORT_TIMEOUT_SECONDS), "bind-dn", "cn=" + changedName + "," + FakeLdapDirectory.BASE_DN));
			Duration waited = Duration.ofNanos(System.nanoTime() - start);

			assertNoLdapServer(change);
			assertThat(waited).as("the wait of the save, below the default timeout")
				.isLessThan(SHORT_TIMEOUT_AND_A_MARGIN);
			silent.awaitAConnection();
			assertThat(change).bodyText()
				.doesNotContain(silent.ldapUrl())
				.doesNotContain("127.0.0.1")
				.doesNotContain(changedName)
				.doesNotContain(changedPassword);
			assertThat(output.getAll()).doesNotContain(changedName).doesNotContain(changedPassword);
		}
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).bodyJson().extractingPath(item("server-urls")).asArray().containsExactly(directory.url());
		assertThat(read).bodyJson().extractingPath(item("timeout-seconds")).isEqualTo(5);
		assertThat(theOnlySecretId()).as("the kept bind password").isEqualTo(secretId);
	}

	@Test
	void patchSavesTheConfigurationWhenTheFirstServerNeverAnswersAndTheSecondServerAcceptsTheBind() {
		try (SilentLdapServer silent = new SilentLdapServer()) {
			MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
					with(plainLdap(directory(List.of(silent.ldapUrl(), directory.url()), bindPassword)),
							"timeout-seconds", TIMEOUT_FOR_AN_ANSWER_SECONDS));

			assertThat(change).hasStatusOk();
			assertThat(change).bodyJson().extractingPath(item("server-urls")).asArray()
				.containsExactly(silent.ldapUrl(), directory.url());
		}
		assertThat(directory.binds()).containsExactly(Bind.of(BIND_DN, true));
	}

	@Test
	void patchBindsWithTheKeptBindPasswordWhenTheConfigurationHasNoBindPasswordAndTheSameServerUrls() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();

		MvcTestResult change = save(admin, plainLdap(directory(List.of(directory.url()), null)));

		assertThat(change).hasStatusOk();
		assertThat(directory.binds()).as("the binds of the 2 saves")
			.containsExactly(Bind.of(BIND_DN, true), Bind.of(BIND_DN, true));
	}

	@Test
	void patchSendsNoBindWhenTheConfigurationAddsAServerUrlWithoutABindPassword() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, plainLdap(directory(List.of(directory.url()), bindPassword))))
			.as("the save of the LDAP configuration")
			.hasStatusOk();
		assertThat(directory.binds()).as("the bind of the save").hasSize(1);

		MvcTestResult change = save(admin, plainLdap(directory(List.of(directory.url(), secondDirectory.url()), null)));

		assertInvalidValue(change);
		assertThat(directory.binds()).as("the binds at the stored server URL after the refused change").hasSize(1);
		assertThat(secondDirectory.binds()).as("the binds at the new server URL").isEmpty();
	}

	@Test
	void patchWritesNoWarningWhenTheLdapServerRefusesTheBind(CapturedOutput output) {
		MvcTestResult change = save(LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
				plainLdap(directory(List.of(directory.url()), newBindPassword())));

		assertBindRefused(change);
		assertThat(warningLines(output)).isEmpty();
	}

	@Test
	void patchKeepsTheGroupSearchAndTheRoleMapWhenAnAdminSavesTheLdapConfiguration() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);

		MvcTestResult change = save(admin, withRoleMapping(plainLdap(directory(List.of(directory.url()), bindPassword)),
				List.of(roleMapItem(ADMINS_DN, "ADMIN"), roleMapItem(STAFF_DN, "MEMBER"))));

		assertThat(change).hasStatusOk();
		assertRoleMappingIn(change);
		MvcTestResult read = SettingsRequests.read(mvc, admin);
		assertThat(read).hasStatusOk();
		assertRoleMappingIn(read);
		Document stored = storedDirectories().getFirst();
		assertThat(stored.getString("group-search-base")).as("the stored group search base").isEqualTo(GROUPS_DN);
		assertThat(stored.getString("group-search-filter")).as("the stored group search filter")
			.isEqualTo(MEMBER_FILTER);
		assertThat(stored.getList("role-map", Document.class)).as("the stored role map")
			.extracting(item -> item.getString("group") + " " + item.getString("role"))
			.containsExactly(ADMINS_DN + " ADMIN", STAFF_DN + " MEMBER");
	}

	@Test
	void patchGivesInvalidSettingsAndKeepsTheStoredRoleMappingWhenTheGroupSearchHasAFault() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, validRoleMapping())).as("the save of the LDAP configuration with role mapping")
			.hasStatusOk();
		List<Document> before = storedDirectories();
		directory.forgetRequests();
		Map<String, Map<String, Object>> faults = new LinkedHashMap<>();
		faults.put("the group search base alone", without(validRoleMapping(), "group-search-filter"));
		faults.put("the group search filter alone", without(validRoleMapping(), "group-search-base"));
		faults.put("a group search base that is not a DN", with(validRoleMapping(), "group-search-base", "groups"));
		faults.put("a group search filter that is not a filter",
				with(validRoleMapping(), "group-search-filter", "(member={0}"));
		faults.put("a group search filter without {0}",
				with(validRoleMapping(), "group-search-filter", "(objectClass=groupOfNames)"));

		faults.forEach((fault, directoryWithFault) -> {
			MvcTestResult change = save(admin, directoryWithFault);

			assertInvalidLdapConfiguration(change, fault);
		});
		assertThat(directory.binds()).as("the binds of the refused changes").isEmpty();
		assertThat(storedDirectories()).as("the stored LDAP configuration").isEqualTo(before);
	}

	@Test
	void patchGivesInvalidSettingsAndKeepsTheStoredRoleMappingWhenTheRoleMapHasAFault() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, validRoleMapping())).as("the save of the LDAP configuration with role mapping")
			.hasStatusOk();
		List<Document> before = storedDirectories();
		directory.forgetRequests();
		Map<String, Map<String, Object>> faults = new LinkedHashMap<>();
		faults.put("a role map without a group search",
				without(without(validRoleMapping(), "group-search-base"), "group-search-filter"));
		faults.put("a group search without a role map", without(validRoleMapping(), "role-map"));
		faults.put("a group that is not a DN",
				with(validRoleMapping(), "role-map", List.of(roleMapItem("admins", "ADMIN"))));
		faults.put("a role other than ADMIN or MEMBER",
				with(validRoleMapping(), "role-map", List.of(roleMapItem(ADMINS_DN, "OWNER"))));

		faults.forEach((fault, directoryWithFault) -> {
			MvcTestResult change = save(admin, directoryWithFault);

			assertInvalidLdapConfiguration(change, fault);
		});
		assertThat(directory.binds()).as("the binds of the refused changes").isEmpty();
		assertThat(storedDirectories()).as("the stored LDAP configuration").isEqualTo(before);
	}

	@Test
	void patchGivesInvalidSettingsAndKeepsTheStoredRoleMappingWhenTheGroupSearchBaseHasABadEscapeOrABadHexValue(
			CapturedOutput output) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, validRoleMapping())).as("the save of the LDAP configuration with role mapping")
			.hasStatusOk();
		List<Document> before = storedDirectories();
		directory.forgetRequests();
		String marker = newMarker();
		int start = output.getAll().length();

		for (String base : dnsWithABadEscapeOrABadHexValue(marker)) {
			MvcTestResult change = save(admin, with(validRoleMapping(), "group-search-base", base));

			assertInvalidLdapConfiguration(change, "the group search base " + base);
			assertThat(LoginRequests.bodyOf(change)).as("the response to %s", base).doesNotContain(marker);
		}
		assertThat(directory.binds()).as("the binds of the refused changes").isEmpty();
		assertThat(storedDirectories()).as("the stored LDAP configuration").isEqualTo(before);
		assertThat(output.getAll().substring(start)).as("the log of the refused changes").doesNotContain(marker);
	}

	@Test
	void patchGivesInvalidSettingsAndKeepsTheStoredRoleMappingWhenAGroupOfTheRoleMapHasABadEscapeOrABadHexValue(
			CapturedOutput output) {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, validRoleMapping())).as("the save of the LDAP configuration with role mapping")
			.hasStatusOk();
		List<Document> before = storedDirectories();
		directory.forgetRequests();
		String marker = newMarker();
		int start = output.getAll().length();

		for (String group : dnsWithABadEscapeOrABadHexValue(marker)) {
			MvcTestResult change = save(admin,
					with(validRoleMapping(), "role-map", List.of(roleMapItem(group, "ADMIN"))));

			assertInvalidLdapConfiguration(change, "the group " + group);
			assertThat(LoginRequests.bodyOf(change)).as("the response to %s", group).doesNotContain(marker);
		}
		assertThat(directory.binds()).as("the binds of the refused changes").isEmpty();
		assertThat(storedDirectories()).as("the stored LDAP configuration").isEqualTo(before);
		assertThat(output.getAll().substring(start)).as("the log of the refused changes").doesNotContain(marker);
	}

	@Test
	void patchGivesInvalidSettingsAndKeepsTheStoredRoleMapWhenTheRoleMapHas51Items() {
		String admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		assertThat(save(admin, with(validRoleMapping(), "role-map", roleMapOf(50))))
			.as("the save of a role map with 50 items")
			.hasStatusOk();
		directory.forgetRequests();

		MvcTestResult change = save(admin, with(validRoleMapping(), "role-map", roleMapOf(51)));

		assertInvalidLdapConfiguration(change, "a role map with 51 items");
		assertThat(directory.binds()).as("the binds of the refused change").isEmpty();
		assertThat(storedDirectories().getFirst().getList("role-map", Document.class)).as("the stored role map")
			.hasSize(50);
	}

	/** A change of the LDAP configuration with the items, as the HTTP client sends it. */
	@SafeVarargs
	private MvcTestResult save(String sessionJwt, Map<String, Object>... directories) {
		return SettingsRequests.change(mvc, sessionJwt,
				SettingsRequests.changeBody(KEY, JSON.writeValueAsString(List.of(directories))));
	}

	/**
	 * An LDAP configuration of a change without the plain-LDAP option and without the timeout; without a bind password
	 * when it is null.
	 */
	private static Map<String, Object> directory(List<String> serverUrls, String bindPassword) {
		Map<String, Object> directory = new LinkedHashMap<>();
		directory.put("id", "corp");
		directory.put("server-urls", serverUrls);
		directory.put("bind-dn", BIND_DN);
		if (bindPassword != null) {
			directory.put("bind-password", bindPassword);
		}
		directory.put("user-search-base", "ou=people,dc=example,dc=com");
		directory.put("user-search-filter", "(uid={0})");
		directory.put("username-attribute", "uid");
		directory.put("email-attribute", "mail");
		return directory;
	}

	/** An LDAP configuration with the directory ID for the in-memory LDAP directory and the bind password of the case. */
	private Map<String, Object> withId(FakeLdapDirectory server, String id) {
		return with(plainLdap(directory(List.of(server.url()), bindPassword)), "id", id);
	}

	/**
	 * The LDAP configuration of the case for the in-memory LDAP directory, with role mapping: a group search below
	 * {@value #GROUPS_DN} with {@value #MEMBER_FILTER}, and a role map that maps 1 group to {@code ADMIN}.
	 */
	private Map<String, Object> validRoleMapping() {
		return withRoleMapping(plainLdap(directory(List.of(directory.url()), bindPassword)),
				List.of(roleMapItem(ADMINS_DN, "ADMIN")));
	}

	private static Map<String, Object> withRoleMapping(Map<String, Object> directory, List<Map<String, Object>> roleMap) {
		directory.put("group-search-base", GROUPS_DN);
		directory.put("group-search-filter", MEMBER_FILTER);
		directory.put("role-map", roleMap);
		return directory;
	}

	/** 1 item of a role map, as the HTTP client sends it. */
	private static Map<String, Object> roleMapItem(String group, String role) {
		Map<String, Object> item = new LinkedHashMap<>();
		item.put("group", group);
		item.put("role", role);
		return item;
	}

	/** A role map with the number of items, each with another group and the role {@code MEMBER}. */
	private static List<Map<String, Object>> roleMapOf(int items) {
		return IntStream.range(0, items)
			.mapToObj(index -> roleMapItem("cn=group-" + index + "," + GROUPS_DN, "MEMBER"))
			.toList();
	}

	/**
	 * 2 texts with the form of a DN that are no DN: a backslash that is followed neither by a special character nor by
	 * 2 hexadecimal digits, and a value with {@code #} that is not followed by hexadecimal digits. Each holds the
	 * marker, so that a log line or a response with the text is found.
	 */
	private static List<String> dnsWithABadEscapeOrABadHexValue(String marker) {
		return List.of("cn=a\\zz" + marker + "," + GROUPS_DN, "cn=#zz" + marker + "," + GROUPS_DN);
	}

	/** A new random text of letters, which occurs nowhere else in the log. */
	private static String newMarker() {
		return "m" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
	}

	private static Map<String, Object> without(Map<String, Object> directory, String field) {
		directory.remove(field);
		return directory;
	}

	/** The response shows the group search of the case and its role map with 2 items, in their order. */
	private static void assertRoleMappingIn(MvcTestResult response) {
		assertThat(response).bodyJson().extractingPath(item("group-search-base")).isEqualTo(GROUPS_DN);
		assertThat(response).bodyJson().extractingPath(item("group-search-filter")).isEqualTo(MEMBER_FILTER);
		assertThat(response).bodyJson().extractingPath(item("role-map")).asArray().hasSize(2);
		assertThat(response).bodyJson().extractingPath(item("role-map") + "[0]['group']").isEqualTo(ADMINS_DN);
		assertThat(response).bodyJson().extractingPath(item("role-map") + "[0]['role']").isEqualTo("ADMIN");
		assertThat(response).bodyJson().extractingPath(item("role-map") + "[1]['group']").isEqualTo(STAFF_DN);
		assertThat(response).bodyJson().extractingPath(item("role-map") + "[1]['role']").isEqualTo("MEMBER");
	}

	/**
	 * The error {@code invalid-settings} with 1 incorrect setting key, the LDAP configuration. The problem is not part
	 * of the assertion: the rule of the LDAP configuration can name its own problem.
	 */
	private static void assertInvalidLdapConfiguration(MvcTestResult change, String fault) {
		assertThat(change).as("the change with %s", fault).hasStatus(HttpStatus.BAD_REQUEST);
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo(KEY);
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
		return valuePath(KEY) + "[0]['" + field + "']";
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

	/** The error {@code invalid-settings} with 1 incorrect setting key, the LDAP configuration whose bind is refused. */
	private static void assertBindRefused(MvcTestResult change) {
		assertProblemOfTheLdapConfiguration(change, "ldap-bind-refused");
	}

	/** The error {@code invalid-settings} with 1 incorrect setting key, the LDAP configuration without a server. */
	private static void assertNoLdapServer(MvcTestResult change) {
		assertProblemOfTheLdapConfiguration(change, "no-ldap-server");
	}

	private static void assertProblemOfTheLdapConfiguration(MvcTestResult change, String problem) {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, "invalid-settings");
		assertThat(change).bodyJson().extractingPath("$.errors").asArray().hasSize(1);
		assertThat(change).bodyJson().extractingPath("$.errors[0].key").isEqualTo(KEY);
		assertThat(change).bodyJson().extractingPath("$.errors[0].problem").isEqualTo(problem);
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
