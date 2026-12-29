package io.opencelium.core.auth.ldap;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.unboundid.ldap.sdk.ResultCode;
import org.bson.Document;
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
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.testsupport.LdapRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * An LDAP login with role mapping whose group search gets an error result starts no session, also when the person
 * gives the correct username and LDAP password: the response is the 401 response of a wrong name or password, and the
 * application log gets 1 warning line. The warning names the directory ID of the LDAP configuration, the label that
 * the admin needs to correct it, and no group search base, no group search filter, no group, no DN, no username and no
 * password. This applies to the first login, which would make the OpenCelium user, and to a later login of an
 * OpenCelium user with an LDAP link.
 * <p>
 * When no LDAP server answers the group search, the login gets the 503 response {@code ldap-unavailable} of an LDAP
 * login without an LDAP server that answers, and starts no session. The time limit of the LDAP servers applies to the
 * group search, so the login ends after the timeout of the LDAP configuration. Neither the response nor the log shows
 * a group, the group search base, the group search filter, a DN or the server URL.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, no session, and a new fake LDAP directory whose
 * saved LDAP configuration has role mapping and a new random directory ID. The fake LDAP directory answers each search
 * below {@link FakeLdapDirectory#GROUPS_DN} with an error result, or gives it no answer, once the case asks for it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LdapGroupSearchFailureTest {

	/** Longer than the default of 5 seconds, so a login that uses the default ends too early. */
	private static final Duration TIMEOUT = Duration.ofSeconds(7);

	/** The margin of a login after the timeout: generous, so that only a missing time limit reaches it. */
	private static final Duration MARGIN = Duration.ofSeconds(4);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LdapGroupSearchFailureTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final String bindPassword = newSecret();

	private final String directoryId = "corp-" + UUID.randomUUID().toString().substring(0, 8);

	private final String adminsCn = "admins-" + UUID.randomUUID().toString().substring(0, 13);

	private FakeLdapDirectory directory;

	@BeforeEach
	void saveTheLdapConfigurationWithRoleMappingWithoutASessionOrAnotherUser() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), UserDocument.class);
		directory = new FakeLdapDirectory(LdapRequests.BIND_DN, bindPassword);
		LdapRequests.save(mvc, configuration());
		mongo.getCollection("sessions").deleteMany(new Document());
	}

	@AfterEach
	void stopTheLdapDirectory() {
		directory.close();
	}

	@Test
	void loginGivesInvalidCredentialsStartsNoSessionAndWritesOneWarningWhenTheGroupSearchOfTheFirstLoginGetsAnError(
			CapturedOutput output) {
		String username = newUsername();
		String password = newSecret();
		String dn = directory.addAccount(username, username + "@example.com", password);
		directory.addGroup(adminsCn, dn);
		directory.answerEachSearchWith(FakeLdapDirectory.GROUPS_DN, ResultCode.UNWILLING_TO_PERFORM);
		int start = output.getAll().length();

		MvcTestResult login = LoginRequests.logIn(mvc, username, password);

		LoginRequests.assertProblem(login, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		assertThat(directory.searches()).as("the searches at the LDAP directory")
			.contains(new FakeLdapDirectory.Search(FakeLdapDirectory.normalizedDn(FakeLdapDirectory.GROUPS_DN)));
		assertThat(sessionCount()).as("the stored sessions").isZero();
		assertThat(mongo.count(new Query(where("username").is(username)), UserDocument.class))
			.as("the OpenCelium users of the LDAP account")
			.isZero();
		assertOneWarningWithTheDirectoryIdOnly(output.getAll().substring(start), username, password, dn);
		assertThat(LoginRequests.bodyOf(login)).as("the response")
			.doesNotContainIgnoringCase(adminsCn)
			.doesNotContainIgnoringCase(FakeLdapDirectory.GROUPS_DN)
			.doesNotContain(directoryId);
	}

	@Test
	void loginGivesInvalidCredentialsStartsNoSessionAndWritesOneWarningWhenTheGroupSearchOfALinkedUserGetsAnError(
			CapturedOutput output) {
		String username = newUsername();
		String password = newSecret();
		String dn = directory.addAccount(username, username + "@example.com", password);
		directory.addGroup(adminsCn, dn);
		assertThat(LoginRequests.logIn(mvc, username, password)).as("the first LDAP login").hasStatusOk();
		long sessionsAfterTheFirstLogin = sessionCount();
		directory.answerEachSearchWith(FakeLdapDirectory.GROUPS_DN, ResultCode.UNWILLING_TO_PERFORM);
		int start = output.getAll().length();

		MvcTestResult login = LoginRequests.logIn(mvc, username, password);

		LoginRequests.assertProblem(login, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		assertThat(sessionCount()).as("the stored sessions after the second login")
			.isEqualTo(sessionsAfterTheFirstLogin);
		assertOneWarningWithTheDirectoryIdOnly(output.getAll().substring(start), username, password, dn);
	}

	/**
	 * A referral as the answer to the group search is an error result: no group would take the role of the person away
	 * without a warning.
	 */
	@Test
	void loginGivesInvalidCredentialsStartsNoSessionAndWritesOneWarningWhenTheGroupSearchGetsAReferral(
			CapturedOutput output) {
		String username = newUsername();
		String password = newSecret();
		String dn = directory.addAccount(username, username + "@example.com", password);
		directory.addGroup(adminsCn, dn);
		String referralHost = newUsername() + ".example.com";
		directory.answerEachSearchWithReferral(FakeLdapDirectory.GROUPS_DN,
				"ldap://" + referralHost + "/" + FakeLdapDirectory.GROUPS_DN);
		int start = output.getAll().length();

		MvcTestResult login = LoginRequests.logIn(mvc, username, password);

		LoginRequests.assertProblem(login, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		assertThat(sessionCount()).as("the stored sessions").isZero();
		assertOneWarningWithTheDirectoryIdOnly(output.getAll().substring(start), username, password, dn);
		assertThat(output.getAll().substring(start)).as("the log of the login").doesNotContain(referralHost);
		assertThat(LoginRequests.bodyOf(login)).as("the response").doesNotContain(referralHost);
	}

	/**
	 * The wait of the login has a bound: the timeout of 7 seconds of the case and a margin for the user search, the
	 * binds and the request itself. Without a time limit for the group search, the test fails at the bound instead of
	 * waiting for the end of the held search.
	 */
	@Test
	void loginGivesLdapUnavailableAndStartsNoSessionWhenNoLdapServerAnswersTheGroupSearch(CapturedOutput output) {
		Map<String, Object> withTheTimeout = configuration();
		withTheTimeout.put("timeout-seconds", TIMEOUT.toSeconds());
		LdapRequests.save(mvc, withTheTimeout);
		mongo.getCollection("sessions").deleteMany(new Document());
		String username = newUsername();
		String password = newSecret();
		String dn = directory.addAccount(username, username + "@example.com", password);
		directory.addGroup(adminsCn, dn);
		directory.neverAnswerEachSearchOf(FakeLdapDirectory.GROUPS_DN);
		int start = output.getAll().length();

		long begin = System.nanoTime();
		MvcTestResult login = assertTimeoutPreemptively(TIMEOUT.plus(MARGIN),
				() -> LoginRequests.logIn(mvc, username, password));

		assertThat(Duration.ofNanos(System.nanoTime() - begin)).as("the wait of the login")
			.isGreaterThanOrEqualTo(TIMEOUT);

		LoginRequests.assertProblem(login, HttpStatus.SERVICE_UNAVAILABLE, "ldap-unavailable");
		assertThat(directory.searches()).as("the searches at the LDAP directory")
			.contains(new FakeLdapDirectory.Search(FakeLdapDirectory.normalizedDn(FakeLdapDirectory.GROUPS_DN)));
		assertThat(sessionCount()).as("the stored sessions").isZero();
		assertThat(mongo.count(new Query(where("username").is(username)), UserDocument.class))
			.as("the OpenCelium users of the LDAP account")
			.isZero();
		assertThat(LoginRequests.bodyOf(login)).as("the response")
			.doesNotContainIgnoringCase(adminsCn)
			.doesNotContainIgnoringCase(FakeLdapDirectory.GROUPS_DN)
			.doesNotContain(LdapRequests.MEMBER_FILTER)
			.doesNotContainIgnoringCase(dn)
			.doesNotContain(directory.url());
		assertThat(output.getAll().substring(start)).as("the log of the login")
			.doesNotContainIgnoringCase(adminsCn)
			.doesNotContainIgnoringCase(FakeLdapDirectory.GROUPS_DN)
			.doesNotContain(LdapRequests.MEMBER_FILTER)
			.doesNotContainIgnoringCase(dn)
			.doesNotContain(directory.url())
			.doesNotContain(username)
			.doesNotContain(password)
			.doesNotContain(bindPassword);
	}

	/**
	 * The LDAP configuration of the case: the fake LDAP directory with the directory ID of the case, and role mapping
	 * that maps the group of {@link #adminsCn} to {@code ADMIN}.
	 */
	private Map<String, Object> configuration() {
		Map<String, Object> configuration = LdapRequests.directory(directory, bindPassword);
		configuration.put("id", directoryId);
		return LdapRequests.withRoleMapping(configuration,
				LdapRequests.roleMapItem("cn=" + adminsCn + "," + FakeLdapDirectory.GROUPS_DN, "ADMIN"));
	}

	/**
	 * The log of the login has exactly 1 warning line. The line has the directory ID and no value of the role mapping
	 * or of the login: no group, no group search base, no group search filter, no DN, no username, no LDAP password and
	 * no bind password.
	 */
	private void assertOneWarningWithTheDirectoryIdOnly(String log, String username, String password, String dn) {
		List<String> warnings = log.lines().filter(line -> line.contains(" WARN ")).toList();
		assertThat(warnings).as("the warning lines of the login")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(directoryId));
		assertThat(log).as("the log of the login")
			.doesNotContainIgnoringCase(adminsCn)
			.doesNotContainIgnoringCase(FakeLdapDirectory.GROUPS_DN)
			.doesNotContain(LdapRequests.MEMBER_FILTER)
			.doesNotContainIgnoringCase(dn)
			.doesNotContain(username)
			.doesNotContain(password)
			.doesNotContain(bindPassword);
	}

	private long sessionCount() {
		return mongo.getCollection("sessions").countDocuments();
	}

	private static String newUsername() {
		return "ldap-" + UUID.randomUUID().toString().substring(0, 13);
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newSecret() {
		return UUID.randomUUID().toString();
	}

}
