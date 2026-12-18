package io.opencelium.core.auth.ldap;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.unboundid.ldap.sdk.ResultCode;
import org.assertj.core.api.InstanceOfAssertFactories;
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
import io.opencelium.core.testsupport.fake.FakeLdapDirectory.Bind;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * An installation with more than 1 LDAP configuration. A login with a name that no OpenCelium user has searches the
 * LDAP configurations in the order of the list, and only the first LDAP configuration that finds exactly 1 LDAP
 * account binds with the LDAP password. The new OpenCelium user gets an LDAP link with the directory ID of that LDAP
 * configuration. A later login of the LDAP OpenCelium user binds only at the LDAP configuration of the directory ID of
 * its LDAP link, and without that LDAP configuration it gets the response of a wrong name or password and sends no
 * request.
 * <p>
 * The search skips an LDAP configuration without an answer and searches the next one. When the login then fails, it
 * gets the status code 503 with the code {@code ldap-unavailable}, also for a wrong LDAP password. After a refused
 * bind the login still searches the next LDAP configurations, but binds at none of them, so a wrong LDAP password
 * also gets 503 when a later LDAP configuration has no answer: the status code does not show which usernames exist.
 * An LDAP configuration whose server refuses the bind DN writes the warning with its directory ID for the admin, and
 * the search goes on with the next one; without an LDAP configuration without an answer, a failed login gets the
 * response of a wrong name or password.
 * <p>
 * 2 LDAP directories can hold the same DN for 2 persons. The person of the second LDAP directory never gets the
 * OpenCelium user of the LDAP link of the first one: its first login gets the status code 409 with the code
 * {@code username-taken} when its username belongs to that user.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user and 2 fake LDAP directories, each with its own
 * bind password: {@code corp} first and {@code partners} second, in the saved LDAP configurations. The user search
 * filter of {@code partners} finds an LDAP account by its uid or by its email. The cases do not count the requests of
 * the save.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LdapDirectoriesLoginTest {

	private static final String ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String CORP = "corp";

	private static final String PARTNERS = "partners";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LdapDirectoriesLoginTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final String corpBindPassword = newPassword();

	private final String partnersBindPassword = newPassword();

	/** The LDAP directory of the first LDAP configuration. */
	private FakeLdapDirectory corp;

	/** The LDAP directory of the second LDAP configuration. */
	private FakeLdapDirectory partners;

	/** The body of the response to a login with a name that no OpenCelium user has, without an LDAP configuration. */
	private String wrongNameBody;

	@BeforeEach
	void saveTheLdapConfigurationsOfTwoNewLdapDirectories() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.getCollection("sessions").deleteMany(new Document());
		mongo.remove(new Query(where("username").ne(ADMIN)), UserDocument.class);
		MvcTestResult wrongName = LoginRequests.logIn(mvc, "nobody-" + UUID.randomUUID(), newPassword());
		LoginRequests.assertProblem(wrongName, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		wrongNameBody = LoginRequests.bodyOf(wrongName);
		corp = new FakeLdapDirectory(LdapRequests.BIND_DN, corpBindPassword);
		partners = new FakeLdapDirectory(LdapRequests.BIND_DN, partnersBindPassword);
		LdapRequests.save(mvc, corpConfiguration(), partnersConfiguration());
		corp.forgetRequests();
		partners.forgetRequests();
	}

	@AfterEach
	void stopTheLdapDirectories() {
		corp.close();
		partners.close();
	}

	@Test
	void loginGivesASessionOfANewUserWithTheDirectoryIdOfTheSecondLdapConfigurationWhenOnlyItHasTheLdapAccount() {
		String password = newPassword();
		String dn = partners.addAccount("bsmith", "bsmith@partner.com", password);

		MvcTestResult login = LoginRequests.logIn(mvc, "bsmith", password);

		assertThat(login).hasStatusOk();
		assertThat(theOnlyNewUser().ldapLink().directoryId()).as("the directory ID of the LDAP link")
			.isEqualTo(PARTNERS);
		assertThat(corp.searches()).as("the searches at the first LDAP directory").isNotEmpty();
		assertThat(corp.binds()).as("the binds at the first LDAP directory")
			.extracting(Bind::dn)
			.doesNotContain(FakeLdapDirectory.normalizedDn(dn));
		assertThat(partners.binds()).as("the binds at the second LDAP directory").contains(Bind.of(dn, true));
	}

	@Test
	void loginGivesASessionOfTheFirstLdapConfigurationAndSendsNoRequestToTheSecondWhenBothHaveTheUsername() {
		String corpPassword = newPassword();
		corp.addAccount("jdoe", "jdoe@example.com", corpPassword);
		partners.addAccount("jdoe", "jdoe@partner.com", newPassword());

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", corpPassword);

		assertThat(login).hasStatusOk();
		assertThat(theOnlyNewUser().ldapLink().directoryId()).as("the directory ID of the LDAP link").isEqualTo(CORP);
		assertThat(partners.requestCount()).as("the requests at the second LDAP directory").isZero();
	}

	/**
	 * The person of the second LDAP directory gives its own LDAP password, but only the first LDAP directory binds. The
	 * second LDAP directory gets the search, and no bind of its LDAP account.
	 */
	@Test
	void loginGivesInvalidCredentialsAndBindsNotAtTheSecondWhenTheFirstHasTheUsernameAndThePasswordIsOfTheSecond() {
		corp.addAccount("jdoe", "jdoe@example.com", newPassword());
		String partnersPassword = newPassword();
		String partnersDn = partners.addAccount("jdoe", "jdoe@partner.com", partnersPassword);

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", partnersPassword);

		assertWrongNameOrPassword(login);
		assertThat(partners.searches()).as("the searches at the second LDAP directory").isNotEmpty();
		assertThat(partners.binds()).as("the binds at the second LDAP directory")
			.extracting(Bind::dn)
			.doesNotContain(FakeLdapDirectory.normalizedDn(partnersDn));
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isZero();
	}

	/**
	 * A name that the first LDAP directory has, with a wrong LDAP password, gets the same status code as a name that no
	 * LDAP directory has, while the second LDAP directory has no answer.
	 */
	@Test
	void loginGivesLdapUnavailableWhenTheFirstHasTheUsernameAndThePasswordIsWrongAndTheSecondHasNoAnswer() {
		String dn = corp.addAccount("jdoe", "jdoe@example.com", newPassword());
		partners.close();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", newPassword());

		LoginRequests.assertProblem(login, HttpStatus.SERVICE_UNAVAILABLE, "ldap-unavailable");
		assertThat(corp.binds()).as("the binds at the first LDAP directory").contains(Bind.of(dn, false));
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isZero();
	}

	@Test
	void loginGivesASessionFromTheSecondLdapConfigurationWhenTheFirstHasNoAnswer() {
		String password = newPassword();
		partners.addAccount("bsmith", "bsmith@partner.com", password);
		corp.close();

		MvcTestResult login = LoginRequests.logIn(mvc, "bsmith", password);

		assertThat(login).hasStatusOk();
		assertThat(theOnlyNewUser().ldapLink().directoryId()).as("the directory ID of the LDAP link")
			.isEqualTo(PARTNERS);
	}

	@Test
	void loginGivesLdapUnavailableWhenTheFirstLdapConfigurationHasNoAnswerAndTheSecondHasNoLdapAccount() {
		corp.close();

		MvcTestResult login = LoginRequests.logIn(mvc, "nobody", newPassword());

		LoginRequests.assertProblem(login, HttpStatus.SERVICE_UNAVAILABLE, "ldap-unavailable");
		assertThat(partners.searches()).as("the searches at the second LDAP directory").isNotEmpty();
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isZero();
	}

	@Test
	void loginGivesLdapUnavailableWhenTheFirstLdapConfigurationHasNoAnswerAndTheLdapPasswordIsWrong() {
		String dn = partners.addAccount("bsmith", "bsmith@partner.com", newPassword());
		corp.close();

		MvcTestResult login = LoginRequests.logIn(mvc, "bsmith", newPassword());

		LoginRequests.assertProblem(login, HttpStatus.SERVICE_UNAVAILABLE, "ldap-unavailable");
		assertThat(partners.binds()).as("the binds at the second LDAP directory").contains(Bind.of(dn, false));
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isZero();
	}

	@Test
	void loginBindsOnlyAtTheLdapConfigurationOfTheDirectoryIdOfTheLinkWhenAnLdapOpenCeliumUserLogsInAgain() {
		String password = newPassword();
		String dn = partners.addAccount("bsmith", "bsmith@partner.com", password);
		logInCorrectly("bsmith", password);
		corp.forgetRequests();
		partners.forgetRequests();

		MvcTestResult login = LoginRequests.logIn(mvc, "bsmith", password);

		assertThat(login).hasStatusOk();
		assertThat(corp.requestCount()).as("the requests at the first LDAP directory").isZero();
		assertThat(partners.binds()).as("the binds at the second LDAP directory").containsExactly(Bind.of(dn, true));
		assertThat(partners.searches()).as("the searches at the second LDAP directory").isEmpty();
	}

	@Test
	void loginGivesInvalidCredentialsAndSendsNoRequestWhenNoLdapConfigurationHasTheDirectoryIdOfTheLink() {
		String password = newPassword();
		corp.addAccount("jdoe", "jdoe@example.com", password);
		logInCorrectly("jdoe", password);
		LdapRequests.save(mvc, partnersConfiguration());
		corp.forgetRequests();
		partners.forgetRequests();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", password);

		assertWrongNameOrPassword(login);
		assertThat(corp.requestCount()).as("the requests at the first LDAP directory").isZero();
		assertThat(partners.requestCount()).as("the requests at the second LDAP directory").isZero();
	}

	/**
	 * The 2 LDAP directories have the same DN for 2 persons, and the first person has an OpenCelium user. While the
	 * first LDAP directory has no answer, the second person logs in with its email, which is no name of an OpenCelium
	 * user, so the search finds its LDAP account in the second LDAP directory. The LDAP link of the first person has
	 * the other directory ID, so the login does not give that user.
	 */
	@Test
	void loginGivesUsernameTakenAndNotTheUserOfTheLinkWhenTheSecondLdapDirectoryHasTheSameDnAndTheFirstHasNoAnswer() {
		String corpPassword = newPassword();
		String corpDn = corp.addAccount("jdoe", "jdoe@example.com", corpPassword);
		String partnersPassword = newPassword();
		String partnersDn = partners.addAccount("jdoe", "jdoe@partner.com", partnersPassword);
		assertThat(FakeLdapDirectory.normalizedDn(partnersDn)).as("the DN in the second LDAP directory")
			.isEqualTo(FakeLdapDirectory.normalizedDn(corpDn));
		logInCorrectly("jdoe", corpPassword);
		UserDocument corpUser = theOnlyNewUser();
		long sessionsBefore = sessionCount();
		corp.close();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe@partner.com", partnersPassword);

		LoginRequests.assertProblem(login, HttpStatus.CONFLICT, "username-taken");
		assertThat(partners.binds()).as("the binds at the second LDAP directory").contains(Bind.of(partnersDn, true));
		assertThat(newUsers()).as("the OpenCelium users other than the default admin").containsExactly(corpUser);
		assertThat(sessionCount()).as("the sessions").isEqualTo(sessionsBefore);
	}

	@Test
	void loginGivesASessionFromTheSecondLdapConfigurationAndWritesTheWarningWhenTheFirstRefusesTheBindDn(
			CapturedOutput output) {
		String password = newPassword();
		partners.addAccount("bsmith", "bsmith@partner.com", password);
		corp.answerEachBindWith(ResultCode.INVALID_CREDENTIALS);

		MvcTestResult login = LoginRequests.logIn(mvc, "bsmith", password);

		assertThat(login).hasStatusOk();
		assertThat(theOnlyNewUser().ldapLink().directoryId()).as("the directory ID of the LDAP link")
			.isEqualTo(PARTNERS);
		assertThat(output.getAll().lines().filter(line -> line.contains(LdapDirectories.CONFIGURATION_WARNING)))
			.as("the warnings of the LDAP configuration")
			.singleElement(InstanceOfAssertFactories.STRING)
			.endsWith(LdapDirectories.CONFIGURATION_WARNING + " Directory ID: " + CORP);
	}

	/** The first LDAP directory answers with a refusal, so the login skips no LDAP configuration without an answer. */
	@Test
	void loginGivesInvalidCredentialsWhenTheFirstLdapConfigurationRefusesTheBindDnAndTheSecondHasNoLdapAccount() {
		corp.answerEachBindWith(ResultCode.INVALID_CREDENTIALS);

		MvcTestResult login = LoginRequests.logIn(mvc, "nobody", newPassword());

		assertWrongNameOrPassword(login);
		assertThat(partners.searches()).as("the searches at the second LDAP directory").isNotEmpty();
	}

	/** The LDAP configuration {@code corp} of the first LDAP directory, with the user search filter {@code (uid={0})}. */
	private Map<String, Object> corpConfiguration() {
		return LdapRequests.directory(corp, corpBindPassword);
	}

	/** The LDAP configuration {@code partners} of the second LDAP directory, whose filter also finds an email. */
	private Map<String, Object> partnersConfiguration() {
		Map<String, Object> item = LdapRequests.directory(partners, partnersBindPassword);
		item.put("id", PARTNERS);
		item.put("user-search-filter", "(|(uid={0})(mail={0}))");
		return item;
	}

	/** A login that the case needs before its step; the assertion fails when it gets no session. */
	private void logInCorrectly(String name, String password) {
		assertThat(LoginRequests.logIn(mvc, name, password)).as("the LDAP login before the step of the case")
			.hasStatusOk();
	}

	/** The response of a wrong name or password: the same body as for a name that no OpenCelium user has. */
	private void assertWrongNameOrPassword(MvcTestResult login) {
		LoginRequests.assertProblem(login, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		assertThat(LoginRequests.bodyOf(login)).as("the body of the response").isEqualTo(wrongNameBody);
	}

	private UserDocument theOnlyNewUser() {
		List<UserDocument> users = newUsers();
		assertThat(users).as("the OpenCelium users other than the default admin").hasSize(1);
		return users.getFirst();
	}

	private List<UserDocument> newUsers() {
		return mongo.find(new Query(where("username").ne(ADMIN)), UserDocument.class);
	}

	private long newUserCount() {
		return mongo.count(new Query(where("username").ne(ADMIN)), UserDocument.class);
	}

	private long sessionCount() {
		return mongo.getCollection("sessions").countDocuments();
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newPassword() {
		return UUID.randomUUID().toString();
	}

}
