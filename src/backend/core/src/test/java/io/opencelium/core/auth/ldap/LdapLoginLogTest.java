package io.opencelium.core.auth.ldap;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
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
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LdapRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * No response and no log line of an LDAP login shows a DN or an email of an LDAP account, an LDAP password, the bind
 * password or a server URL: a DN and an email are personal data, and the errors of the LDAP library can hold them. A
 * refused LDAP login writes its error code to the log: {@code invalid-credentials} for a wrong LDAP password and for 0
 * or 2 LDAP accounts of the username, {@code ldap-unavailable} when no LDAP server answers, {@code user-locked} for a
 * locked LDAP OpenCelium user, and {@code username-taken} and {@code email-taken} when the username or the email of the
 * LDAP account belongs to another OpenCelium user. A successful first LDAP login, which makes the LDAP OpenCelium user,
 * writes none of these values either. An LDAP server that refuses the bind DN, does not accept the user search base as
 * a DN, or answers the user search with a referral gets the response of a wrong name or password, and the log gets 1
 * warning line for the admin, without a value of the login and with no value of the LDAP configuration other than its
 * directory ID. A stored user search base that is not a DN gets the same response and the same warning line, without a
 * request to the LDAP directory: a save refuses such a base, but an LDAP configuration that was saved before that rule
 * can hold one.
 * <p>
 * The usernames, the emails and the passwords of the cases are new and random, so that their absence in the log means
 * something. Each DN and each email holds the username of its LDAP account, so the log has no DN and no email when it
 * has no username. Each case starts with the default admin as the only OpenCelium user and the saved LDAP
 * configuration of a new fake LDAP directory.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LdapLoginLogTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LdapLoginLogTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	private final String bindPassword = newSecret();

	private FakeLdapDirectory directory;

	@BeforeEach
	void saveTheLdapConfigurationOfANewLdapDirectory() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), UserDocument.class);
		directory = new FakeLdapDirectory(LdapRequests.BIND_DN, bindPassword);
		LdapRequests.save(mvc, LdapRequests.directory(directory, bindPassword));
	}

	@AfterEach
	void stopTheLdapDirectory() {
		directory.close();
	}

	@Test
	void loginShowsNoDnEmailOrPasswordInTheLogOrTheResponsesWhenLdapLoginsSucceedAndAreRefused(
			CapturedOutput output) {
		String known = newUsername();
		String knownPassword = newSecret();
		String knownDn = directory.addAccount(known, known + "@example.com", knownPassword);
		String twice = newUsername();
		String firstOfTwiceDn = directory.addAccount(twice, twice, twice + "@example.com", newSecret());
		String secondOfTwiceDn = directory.addAccount(twice, twice + "-2", twice + "-2@example.com", newSecret());
		String unknown = newUsername();
		String wrongPassword = newSecret();
		String otherPassword = newSecret();

		MvcTestResult first = LoginRequests.logIn(mvc, known, knownPassword);
		MvcTestResult wrong = LoginRequests.logIn(mvc, known, wrongPassword);
		MvcTestResult noAccount = LoginRequests.logIn(mvc, unknown, otherPassword);
		MvcTestResult twoAccounts = LoginRequests.logIn(mvc, twice, otherPassword);

		assertThat(first).as("the first LDAP login").hasStatusOk();
		LoginRequests.assertProblem(wrong, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		LoginRequests.assertProblem(noAccount, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		LoginRequests.assertProblem(twoAccounts, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		List<String> hidden = new ArrayList<>(List.of(known, twice, unknown, knownPassword, wrongPassword,
				otherPassword, bindPassword, knownDn, firstOfTwiceDn, secondOfTwiceDn));
		hidden.addAll(serverUrlParts());
		Map<String, MvcTestResult> responses = Map.of("the first LDAP login", first, "the wrong LDAP password", wrong,
				"0 LDAP accounts", noAccount, "2 LDAP accounts", twoAccounts);
		responses.forEach((name, response) -> assertThat(LoginRequests.bodyOf(response))
			.as("the response of %s", name)
			.doesNotContainIgnoringCase(hidden.toArray(String[]::new)));
		assertThat(output.getAll()).as("the log")
			.contains("invalid-credentials")
			.doesNotContainIgnoringCase(hidden.toArray(String[]::new));
		assertThat(configurationWarningLines(output)).as("the warnings of the LDAP configuration").isEmpty();
	}

	@Test
	void loginWritesLdapUnavailableAndNoServerUrlToTheLogWhenNoLdapServerAnswers(CapturedOutput output) {
		String username = newUsername();
		String password = newSecret();
		String dn = directory.addAccount(username, username + "@example.com", password);
		List<String> hidden = new ArrayList<>(List.of(username, password, bindPassword, dn));
		hidden.addAll(serverUrlParts());
		directory.close();

		MvcTestResult login = LoginRequests.logIn(mvc, username, password);

		LoginRequests.assertProblem(login, HttpStatus.SERVICE_UNAVAILABLE, "ldap-unavailable");
		assertThat(LoginRequests.bodyOf(login)).as("the response")
			.doesNotContainIgnoringCase(hidden.toArray(String[]::new));
		assertThat(output.getAll()).as("the log")
			.contains("ldap-unavailable")
			.doesNotContainIgnoringCase(hidden.toArray(String[]::new));
	}

	@Test
	void loginWritesTheConfigurationWarningWithoutAValueToTheLogWhenTheLdapServerRefusesTheBindDn(
			CapturedOutput output) {
		String username = newUsername();
		String password = newSecret();
		String dn = directory.addAccount(username, username + "@example.com", password);
		List<String> hidden = new ArrayList<>(List.of(username, password, bindPassword, LdapRequests.BIND_DN, dn));
		hidden.addAll(serverUrlParts());
		directory.answerEachBindWith(ResultCode.INVALID_CREDENTIALS);

		MvcTestResult login = LoginRequests.logIn(mvc, username, password);

		LoginRequests.assertProblem(login, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		assertThat(configurationWarningLines(output)).as("the warnings of the LDAP configuration")
			.hasSize(1)
			.allSatisfy(line -> assertThat(line).contains(" WARN "));
		assertThat(LoginRequests.bodyOf(login)).as("the response")
			.doesNotContainIgnoringCase(hidden.toArray(String[]::new));
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(hidden.toArray(String[]::new));
	}

	/** The JDK puts the search base in its error for the result code "invalid DN syntax". */
	@Test
	void loginWritesTheConfigurationWarningWithoutAValueToTheLogWhenTheLdapServerDoesNotAcceptTheUserSearchBase(
			CapturedOutput output) {
		directory.answerEachSearchWith(FakeLdapDirectory.PEOPLE_DN, ResultCode.INVALID_DN_SYNTAX);

		assertOneConfigurationWarningWithoutAValue(output, List.of(FakeLdapDirectory.PEOPLE_DN));
	}

	@Test
	void loginWritesTheConfigurationWarningWithoutAValueToTheLogWhenTheLdapServerAnswersTheSearchWithAReferral(
			CapturedOutput output) {
		String referralHost = newUsername() + ".example.com";
		directory.answerEachSearchWithReferral(FakeLdapDirectory.PEOPLE_DN,
				"ldap://" + referralHost + "/" + FakeLdapDirectory.PEOPLE_DN);

		assertOneConfigurationWarningWithoutAValue(output, List.of(FakeLdapDirectory.PEOPLE_DN, referralHost));
	}

	/**
	 * The stored user search base has a bad escape, a form that the JDK refuses with another type of error than the
	 * other forms of a value that is not a DN. The random part of the base shows whether the base reaches the log.
	 */
	@Test
	void loginWritesTheConfigurationWarningWithoutAValueToTheLogWhenTheStoredUserSearchBaseHasABadEscape(
			CapturedOutput output) {
		String username = newUsername();
		String password = newSecret();
		String dn = directory.addAccount(username, username + "@example.com", password);
		String basePart = newUsername();
		String badBase = "ou=" + basePart + "\\zz," + FakeLdapDirectory.BASE_DN;
		mongo.getCollection("settings").updateOne(new Document("_id", "installation"),
				new Document("$set", new Document("ldap.directories.0.user-search-base", badBase)));
		List<String> hidden = new ArrayList<>(List.of(username, password, bindPassword, dn, basePart));
		hidden.addAll(serverUrlParts());

		MvcTestResult login = LoginRequests.logIn(mvc, username, password);

		LoginRequests.assertProblem(login, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		assertThat(configurationWarningLines(output)).as("the warnings of the LDAP configuration")
			.hasSize(1)
			.allSatisfy(line -> assertThat(line).contains(" WARN "));
		assertThat(directory.searches()).as("the searches at the LDAP directory").isEmpty();
		assertThat(LoginRequests.bodyOf(login)).as("the response")
			.doesNotContainIgnoringCase(hidden.toArray(String[]::new));
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(hidden.toArray(String[]::new));
	}

	/**
	 * The name of the login with the taken username is the {@code cn} of its LDAP account, so that the local
	 * OpenCelium user with that username does not take the login.
	 */
	@Test
	void loginWritesTheCodeAndNoDnEmailOrPasswordToTheLogWhenTheUserIsLockedOrItsUsernameOrEmailIsTaken(
			CapturedOutput output) {
		String lockedName = newUsername();
		String lockedPassword = newSecret();
		String lockedDn = directory.addAccount(lockedName, lockedName + "@example.com", lockedPassword);
		String emailName = newUsername();
		String emailPassword = newSecret();
		String emailDn = directory.addAccount(emailName, emailName + "@example.com", emailPassword);
		String emailOwner = newUsername();
		String takenUsername = newUsername();
		String takenUsernameCn = newUsername();
		String takenUsernamePassword = newSecret();
		String takenUsernameDn = directory.addAccount(takenUsername, takenUsernameCn, takenUsername + "@example.com",
				takenUsernamePassword);
		Map<String, Object> uidOrCn = LdapRequests.directory(directory, bindPassword);
		uidOrCn.put("user-search-filter", "(|(uid={0})(cn={0}))");
		LdapRequests.save(mvc, uidOrCn);
		assertThat(LoginRequests.logIn(mvc, lockedName, lockedPassword)).as("the first LDAP login of the locked user")
			.hasStatusOk();
		mongo.updateFirst(new Query(where("username").is(lockedName)), new Update().set("locked", true),
				UserDocument.class);
		UserFixture.aUser(emailOwner, newSecret())
			.withEmail(emailName + "@example.com")
			.storeIn(tenantRunner, documents);
		UserFixture.aUser(takenUsername, newSecret()).storeIn(tenantRunner, documents);

		MvcTestResult locked = LoginRequests.logIn(mvc, lockedName, lockedPassword);
		MvcTestResult emailTaken = LoginRequests.logIn(mvc, emailName, emailPassword);
		MvcTestResult usernameTaken = LoginRequests.logIn(mvc, takenUsernameCn, takenUsernamePassword);

		LoginRequests.assertProblem(locked, HttpStatus.FORBIDDEN, "user-locked");
		LoginRequests.assertProblem(emailTaken, HttpStatus.CONFLICT, "email-taken");
		LoginRequests.assertProblem(usernameTaken, HttpStatus.CONFLICT, "username-taken");
		List<String> hidden = new ArrayList<>(List.of(lockedName, lockedPassword, lockedDn, emailName, emailPassword,
				emailDn, emailOwner, takenUsername, takenUsernameCn, takenUsernamePassword, takenUsernameDn,
				bindPassword));
		hidden.addAll(serverUrlParts());
		Map<String, MvcTestResult> responses = Map.of("the locked user", locked, "the taken email", emailTaken,
				"the taken username", usernameTaken);
		responses.forEach((name, response) -> assertThat(LoginRequests.bodyOf(response))
			.as("the response of %s", name)
			.doesNotContainIgnoringCase(hidden.toArray(String[]::new)));
		assertThat(output.getAll()).as("the log")
			.contains("user-locked", "email-taken", "username-taken")
			.doesNotContainIgnoringCase(hidden.toArray(String[]::new));
	}

	/**
	 * A login with the correct LDAP password gets the response of a wrong name or password, and the log gets exactly 1
	 * warning line. Neither shows a value of the login or of the LDAP configuration, nor one of the further texts.
	 */
	private void assertOneConfigurationWarningWithoutAValue(CapturedOutput output, List<String> furtherHidden) {
		String username = newUsername();
		String password = newSecret();
		String dn = directory.addAccount(username, username + "@example.com", password);
		List<String> hidden = new ArrayList<>(List.of(username, password, bindPassword, LdapRequests.BIND_DN, dn));
		hidden.addAll(serverUrlParts());
		hidden.addAll(furtherHidden);

		MvcTestResult login = LoginRequests.logIn(mvc, username, password);

		LoginRequests.assertProblem(login, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		assertThat(configurationWarningLines(output)).as("the warnings of the LDAP configuration")
			.hasSize(1)
			.allSatisfy(line -> assertThat(line).contains(" WARN "));
		assertThat(LoginRequests.bodyOf(login)).as("the response")
			.doesNotContainIgnoringCase(hidden.toArray(String[]::new));
		assertThat(output.getAll()).as("the log").doesNotContainIgnoringCase(hidden.toArray(String[]::new));
	}

	/** The lines of the output that hold the warning of an LDAP configuration that does not fit the LDAP directory. */
	private static List<String> configurationWarningLines(CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains(LdapDirectories.CONFIGURATION_WARNING)).toList();
	}

	/** The server URL of the LDAP directory, and its address with its port. */
	private List<String> serverUrlParts() {
		String serverUrl = directory.url();
		return List.of(serverUrl, "127.0.0.1:" + URI.create(serverUrl).getPort());
	}

	/** A new random username that occurs nowhere else in the log. */
	private static String newUsername() {
		return "ldap-" + UUID.randomUUID().toString().substring(0, 13);
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newSecret() {
		return UUID.randomUUID().toString();
	}

}
