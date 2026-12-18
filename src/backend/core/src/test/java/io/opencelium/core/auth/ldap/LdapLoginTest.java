package io.opencelium.core.auth.ldap;

import java.net.URI;
import java.nio.file.Path;
import java.text.ParseException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nimbusds.jwt.SignedJWT;
import com.unboundid.ldap.sdk.ResultCode;
import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.AuthenticationProvider;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LdapRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory;
import io.opencelium.core.testsupport.fake.FakeLdapDirectory.Bind;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * A person logs in on the login endpoint with the username and the LDAP password of an LDAP account, and gets a session
 * JWT. At the first LDAP login of an LDAP account core makes an LDAP OpenCelium user with the role {@code MEMBER} and
 * without a password, with the username and the email of the LDAP account, or without an email when the LDAP account
 * has none. A later LDAP login of the LDAP account finds that OpenCelium user through its LDAP link, also with a name
 * that the user search filter finds and that is no username of an OpenCelium user. Core binds only with the DN of the
 * LDAP link for an LDAP OpenCelium user, so an LDAP account with another DN does not log in as that user. An OpenCelium
 * user without an LDAP link gets only the local login strategy: core sends no request to the LDAP directory.
 * <p>
 * A wrong LDAP password, 0 or more than 1 LDAP account for the username, no LDAP configuration and an empty password
 * get the response of a wrong name or password; core sends no empty password to the LDAP directory. The username is a
 * value in the user search filter, never a part of the filter. When no LDAP server answers, an LDAP login gets the
 * status code 503 with the code {@code ldap-unavailable}, and the response shows no server URL; the local login of the
 * default admin still works. A bind DN that the LDAP server refuses gets the response of a wrong name or password, so
 * that the status code does not show which names belong to LDAP OpenCelium users.
 * <p>
 * A locked LDAP OpenCelium user with the correct LDAP password gets the status code 403 with the code
 * {@code user-locked} and no session, also when the name is no username and the user search filter finds its LDAP
 * account. A first LDAP login whose LDAP account has the username or the email of another OpenCelium user gets the
 * status code 409 with the code {@code username-taken} or {@code email-taken}, and core makes no OpenCelium user; an
 * email is compared without a difference between upper case and lower case. These codes come only after a correct
 * LDAP password: a wrong LDAP password gets the response of a wrong name or password.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, a fake LDAP directory with the LDAP account
 * {@code jdoe}, and the saved LDAP configuration of that LDAP directory with the user search filter
 * {@code (uid={0})}. The case does not count the requests of the save.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class LdapLoginTest {

	private static final String ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final JsonMapper JSON = JsonMapper.builder().build();

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LdapLoginTest.class, () -> dataDir);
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
	ApplicationContext context;

	private final String bindPassword = newPassword();

	private final String jdoePassword = newPassword();

	private FakeLdapDirectory directory;

	/** The DN of the LDAP account {@code jdoe}. */
	private String jdoeDn;

	/** The body of the response to a login with a name that no OpenCelium user has, without an LDAP configuration. */
	private String wrongNameBody;

	@BeforeEach
	void saveTheLdapConfigurationOfANewLdapDirectory() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.remove(new Query(where("username").ne(ADMIN)), UserDocument.class);
		MvcTestResult wrongName = LoginRequests.logIn(mvc, newName(), newPassword());
		LoginRequests.assertProblem(wrongName, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		wrongNameBody = LoginRequests.bodyOf(wrongName);
		directory = new FakeLdapDirectory(LdapRequests.BIND_DN, bindPassword);
		jdoeDn = directory.addAccount("jdoe", "jdoe@example.com", jdoePassword);
		LdapRequests.save(mvc, LdapRequests.directory(directory, bindPassword));
		mongo.getCollection("sessions").deleteMany(new Document());
		directory.forgetRequests();
	}

	@AfterEach
	void stopTheLdapDirectory() {
		directory.close();
	}

	@Test
	void loginGivesASessionJwtOfANewLdapOpenCeliumUserWhenTheUsernameIsUnknownAndTheLdapPasswordIsCorrect() {
		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);

		assertThat(login).hasStatusOk();
		UserDocument user = theOnlyNewUser();
		assertThat(user.username()).isEqualTo("jdoe");
		assertThat(user.email()).isEqualTo("jdoe@example.com");
		assertThat(user.roles()).as("the roles of the new OpenCelium user").containsExactly(Roles.MEMBER);
		assertThat(user.passwordHash()).as("the password hash of the new OpenCelium user").isNull();
		assertThat(user.locked()).as("the lock of the new OpenCelium user").isFalse();
		assertThat(user.ldapLink()).as("the LDAP link of the new OpenCelium user").isNotNull();
		assertThat(subjectOf(login)).as("the OpenCelium user of the session JWT").isEqualTo(user.id());
	}

	@Test
	void loginGivesASessionJwtOfANewLdapOpenCeliumUserWithoutAnEmailWhenTheLdapAccountHasNoEmail() {
		String asmithPassword = newPassword();
		directory.addAccount("asmith", null, asmithPassword);

		MvcTestResult login = LoginRequests.logIn(mvc, "asmith", asmithPassword);

		assertThat(login).hasStatusOk();
		UserDocument user = theOnlyNewUser();
		assertThat(user.username()).isEqualTo("asmith");
		assertThat(user.email()).as("the email of the new OpenCelium user").isNull();
		assertThat(user.ldapLink()).as("the LDAP link of the new OpenCelium user").isNotNull();
		assertThat(subjectOf(login)).as("the OpenCelium user of the session JWT").isEqualTo(user.id());
	}

	@Test
	void loginGivesASessionOfTheSameOpenCeliumUserWhenThePersonLogsInAgain() {
		String first = subjectOf(logInCorrectly("jdoe", jdoePassword));

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);

		assertThat(login).hasStatusOk();
		assertThat(subjectOf(login)).as("the OpenCelium user of the second session JWT").isEqualTo(first);
		assertThat(theOnlyNewUser().id()).as("the only OpenCelium user other than the default admin").isEqualTo(first);
	}

	@Test
	void loginGivesASessionOfTheOpenCeliumUserOfTheLdapLinkWhenTheNameIsNoUsernameAndTheFilterFindsTheLdapAccount() {
		String rroePassword = newPassword();
		directory.addAccount("rroe", "Richard Roe", "rroe@example.com", rroePassword);
		saveTheUidOrCnFilter();
		String first = subjectOf(logInCorrectly("Richard Roe", rroePassword));

		MvcTestResult login = LoginRequests.logIn(mvc, "Richard Roe", rroePassword);

		assertThat(login).hasStatusOk();
		assertThat(subjectOf(login)).as("the OpenCelium user of the second session JWT").isEqualTo(first);
		UserDocument user = theOnlyNewUser();
		assertThat(user.id()).as("the only OpenCelium user other than the default admin").isEqualTo(first);
		assertThat(user.username()).isEqualTo("rroe");
	}

	@Test
	void loginBindsOnlyWithTheDnOfTheLdapLinkWhenAnLdapOpenCeliumUserLogsIn() {
		String first = subjectOf(logInCorrectly("jdoe", jdoePassword));
		directory.forgetRequests();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);

		assertThat(login).hasStatusOk();
		assertThat(subjectOf(login)).as("the OpenCelium user of the session JWT").isEqualTo(first);
		assertThat(directory.binds()).as("the binds at the LDAP directory").containsExactly(Bind.of(jdoeDn, true));
		assertThat(directory.searches()).as("the searches at the LDAP directory").isEmpty();
	}

	@Test
	void loginGivesInvalidCredentialsAndNoBindWithTheNewDnWhenTheLdapAccountOfTheLinkHasAnotherDn() {
		logInCorrectly("jdoe", jdoePassword);
		String movedDn = directory.renameAccount(jdoeDn, "jdoe-moved");
		directory.forgetRequests();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);

		assertWrongNameOrPassword(login);
		assertThat(directory.binds()).as("the binds at the LDAP directory")
			.extracting(Bind::dn)
			.doesNotContain(FakeLdapDirectory.normalizedDn(movedDn));
	}

	@Test
	void loginGivesASessionAndSendsNoRequestToTheLdapDirectoryWhenTheDefaultAdminLogsIn() {
		MvcTestResult login = LoginRequests.logIn(mvc, ADMIN, SetupContext.FIRST_ADMIN_PASSWORD);

		assertThat(login).hasStatusOk();
		assertThat(subjectOf(login)).as("the OpenCelium user of the session JWT").isEqualTo(theDefaultAdmin().id());
		assertThat(directory.requestCount()).as("the requests at the LDAP directory").isZero();
	}

	@Test
	void loginGivesInvalidCredentialsAndSendsNoRequestWhenALocalUserGivesTheLdapPasswordOfAnLdapAccountWithItsName() {
		String asmithLdapPassword = newPassword();
		directory.addAccount("asmith", "asmith@example.com", asmithLdapPassword);
		UserFixture.aUser("asmith", newPassword()).storeIn(tenantRunner, documents);

		MvcTestResult login = LoginRequests.logIn(mvc, "asmith", asmithLdapPassword);

		assertWrongNameOrPassword(login);
		assertThat(directory.requestCount()).as("the requests at the LDAP directory").isZero();
	}

	@Test
	void loginGivesInvalidCredentialsAndMakesNoOpenCeliumUserWhenTheLdapPasswordIsWrong() {
		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", newPassword());

		assertWrongNameOrPassword(login);
		assertThat(directory.binds()).as("the binds at the LDAP directory").contains(Bind.of(jdoeDn, false));
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isZero();
	}

	@Test
	void loginGivesInvalidCredentialsWhenAnLdapOpenCeliumUserGivesAWrongLdapPassword() {
		logInCorrectly("jdoe", jdoePassword);
		directory.forgetRequests();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", newPassword());

		assertWrongNameOrPassword(login);
		assertThat(directory.binds()).as("the binds at the LDAP directory").containsExactly(Bind.of(jdoeDn, false));
	}

	@Test
	void loginGivesInvalidCredentialsAndMakesNoOpenCeliumUserWhenNoLdapAccountHasTheUsername() {
		MvcTestResult login = LoginRequests.logIn(mvc, "nobody", newPassword());

		assertWrongNameOrPassword(login);
		assertThat(directory.searches()).as("the searches for the LDAP account").isNotEmpty();
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isZero();
	}

	@Test
	void loginGivesInvalidCredentialsAndBindsWithNoLdapAccountWhenTwoLdapAccountsHaveTheUsername() {
		String secondDn = directory.addAccount("jdoe", "jdoe-2", "jdoe2@example.com", jdoePassword);

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);

		assertWrongNameOrPassword(login);
		assertThat(directory.searches()).as("the searches for the LDAP account").isNotEmpty();
		assertThat(directory.binds()).as("the binds at the LDAP directory")
			.extracting(Bind::dn)
			.doesNotContain(FakeLdapDirectory.normalizedDn(jdoeDn), FakeLdapDirectory.normalizedDn(secondDn));
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isZero();
	}

	@Test
	void loginGivesInvalidCredentialsAndSendsNoRequestWhenAnLdapOpenCeliumUserLogsInWithoutAnLdapConfiguration() {
		logInCorrectly("jdoe", jdoePassword);
		LdapRequests.save(mvc);
		directory.forgetRequests();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);

		assertWrongNameOrPassword(login);
		assertThat(directory.requestCount()).as("the requests at the LDAP directory").isZero();
	}

	@Test
	void loginGivesInvalidCredentialsAndSendsNoEmptyPasswordToTheLdapDirectoryWhenThePasswordIsEmpty() {
		logInCorrectly("jdoe", jdoePassword);
		String asmithDn = directory.addAccount("asmith", "asmith@example.com", newPassword());
		directory.forgetRequests();

		MvcTestResult ldapUser = LoginRequests.logIn(mvc, "jdoe", "");
		MvcTestResult unknownName = LoginRequests.logIn(mvc, "asmith", "");

		assertWrongNameOrPassword(ldapUser);
		assertWrongNameOrPassword(unknownName);
		assertThat(directory.binds()).as("the binds at the LDAP directory")
			.extracting(Bind::dn)
			.doesNotContain(FakeLdapDirectory.normalizedDn(jdoeDn), FakeLdapDirectory.normalizedDn(asmithDn));
	}

	@Test
	void loginGivesInvalidCredentialsAndNoBindWithTheDnOfAnotherLdapAccountWhenTheUsernameIsAWildcard() {
		MvcTestResult login = LoginRequests.logIn(mvc, "jd*", jdoePassword);

		assertWrongNameOrPassword(login);
		assertThat(directory.searches()).as("the searches for the LDAP account").isNotEmpty();
		assertThat(directory.binds()).as("the binds at the LDAP directory")
			.extracting(Bind::dn)
			.doesNotContain(FakeLdapDirectory.normalizedDn(jdoeDn));
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isZero();
	}

	@Test
	void loginGivesASessionWhenTheUsernameOfTheLdapAccountHasTheSpecialCharactersOfAnLdapFilter() {
		String username = "a*(b)\\c";
		String password = newPassword();
		directory.addAccount(username, "special", "special@example.com", password);
		directory.addAccount("ab", "ab@example.com", newPassword());

		MvcTestResult login = logInWithAnyText(username, password);

		assertThat(login).hasStatusOk();
		UserDocument user = theOnlyNewUser();
		assertThat(user.username()).isEqualTo(username);
		assertThat(subjectOf(login)).as("the OpenCelium user of the session JWT").isEqualTo(user.id());
	}

	@Test
	void loginGivesLdapUnavailableWithoutAServerUrlWhenNoLdapServerAnswersAndTheDefaultAdminStillLogsIn() {
		String serverUrl = directory.url();
		directory.close();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);

		LoginRequests.assertProblem(login, HttpStatus.SERVICE_UNAVAILABLE, "ldap-unavailable");
		assertNoServerUrl(login, serverUrl);
		assertThat(LoginRequests.logIn(mvc, ADMIN, SetupContext.FIRST_ADMIN_PASSWORD))
			.as("the login of the default admin")
			.hasStatusOk();
	}

	@Test
	void loginGivesLdapUnavailableWithoutAServerUrlWhenAnLdapOpenCeliumUserLogsInAndNoLdapServerAnswers() {
		logInCorrectly("jdoe", jdoePassword);
		String serverUrl = directory.url();
		directory.close();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);

		LoginRequests.assertProblem(login, HttpStatus.SERVICE_UNAVAILABLE, "ldap-unavailable");
		assertNoServerUrl(login, serverUrl);
	}

	@Test
	void loginGivesInvalidCredentialsAndMakesNoOpenCeliumUserWhenTheLdapServerRefusesTheBindOfTheBindDn() {
		directory.answerEachBindWith(ResultCode.INVALID_CREDENTIALS);

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);

		assertWrongNameOrPassword(login);
		assertThat(directory.binds()).as("the binds at the LDAP directory")
			.contains(Bind.of(LdapRequests.BIND_DN, false));
		assertThat(newUserCount()).as("the OpenCelium users other than the default admin").isZero();
	}

	@Test
	void loginGivesUserLockedAndStartsNoSessionWhenALockedLdapOpenCeliumUserGivesTheCorrectLdapPassword() {
		logInCorrectly("jdoe", jdoePassword);
		lock("jdoe");
		long sessionsBefore = sessionCount();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", jdoePassword);

		LoginRequests.assertProblem(login, HttpStatus.FORBIDDEN, "user-locked");
		assertThat(sessionCount()).as("the sessions").isEqualTo(sessionsBefore);
	}

	@Test
	void loginGivesInvalidCredentialsWhenALockedLdapOpenCeliumUserGivesAWrongLdapPassword() {
		logInCorrectly("jdoe", jdoePassword);
		lock("jdoe");
		directory.forgetRequests();

		MvcTestResult login = LoginRequests.logIn(mvc, "jdoe", newPassword());

		assertWrongNameOrPassword(login);
		assertThat(directory.binds()).as("the binds at the LDAP directory").containsExactly(Bind.of(jdoeDn, false));
	}

	@Test
	void loginGivesUserLockedAndStartsNoSessionWhenTheFilterFindsTheLdapAccountOfALockedUserForANameThatIsNoUsername() {
		String rroePassword = newPassword();
		directory.addAccount("rroe", "Richard Roe", "rroe@example.com", rroePassword);
		saveTheUidOrCnFilter();
		logInCorrectly("Richard Roe", rroePassword);
		lock("rroe");
		long sessionsBefore = sessionCount();

		MvcTestResult login = LoginRequests.logIn(mvc, "Richard Roe", rroePassword);

		LoginRequests.assertProblem(login, HttpStatus.FORBIDDEN, "user-locked");
		assertThat(sessionCount()).as("the sessions").isEqualTo(sessionsBefore);
	}

	/**
	 * The name of the login is the {@code cn} of the LDAP account, so the local OpenCelium user with the username of
	 * the LDAP account does not take the login: the user search filter finds the LDAP account, and its username is
	 * taken.
	 */
	@Test
	void loginGivesUsernameTakenAndMakesNoOpenCeliumUserWhenAnotherOpenCeliumUserHasTheUsernameOfTheLdapAccount() {
		String rroePassword = newPassword();
		directory.addAccount("rroe", "Richard Roe", "rroe@example.com", rroePassword);
		saveTheUidOrCnFilter();
		UserDocument local = storedUser(
				UserFixture.aUser("rroe", newPassword()).storeIn(tenantRunner, documents).id());
		long sessionsBefore = sessionCount();

		MvcTestResult login = LoginRequests.logIn(mvc, "Richard Roe", rroePassword);

		LoginRequests.assertProblem(login, HttpStatus.CONFLICT, "username-taken");
		assertThat(newUsers()).as("the OpenCelium users other than the default admin").containsExactly(local);
		assertThat(sessionCount()).as("the sessions").isEqualTo(sessionsBefore);
	}

	/**
	 * The username of the LDAP account is the email of a local OpenCelium user. A new user with that username would
	 * take the login of the local user by email, because a login looks up a name as a username first.
	 */
	@Test
	void loginGivesUsernameTakenAndMakesNoOpenCeliumUserWhenTheUsernameOfTheLdapAccountIsTheEmailOfAnotherUser() {
		String ownerPassword = newPassword();
		UserDocument owner = storedUser(UserFixture.aUser("owner", ownerPassword)
			.withEmail("owner@example.com")
			.storeIn(tenantRunner, documents)
			.id());
		String otherPassword = newPassword();
		directory.addAccount("owner@example.com", "Other Person", "other@example.com", otherPassword);
		saveTheUidOrCnFilter();
		long sessionsBefore = sessionCount();

		MvcTestResult login = LoginRequests.logIn(mvc, "Other Person", otherPassword);

		LoginRequests.assertProblem(login, HttpStatus.CONFLICT, "username-taken");
		assertThat(newUsers()).as("the OpenCelium users other than the default admin").containsExactly(owner);
		assertThat(sessionCount()).as("the sessions").isEqualTo(sessionsBefore);
		assertThat(LoginRequests.logIn(mvc, "owner@example.com", ownerPassword))
			.as("the login of the local user with its email")
			.hasStatusOk();
	}

	@Test
	void loginGivesEmailTakenAndMakesNoOpenCeliumUserWhenAnotherUserHasTheEmailOfTheLdapAccountInOtherLetterCase() {
		String asmithPassword = newPassword();
		directory.addAccount("asmith", "ASmith@Example.COM", asmithPassword);
		UserDocument alice = storedUser(UserFixture.aUser("alice", newPassword())
			.withEmail("asmith@example.com")
			.storeIn(tenantRunner, documents)
			.id());
		long sessionsBefore = sessionCount();

		MvcTestResult login = LoginRequests.logIn(mvc, "asmith", asmithPassword);

		LoginRequests.assertProblem(login, HttpStatus.CONFLICT, "email-taken");
		assertThat(newUsers()).as("the OpenCelium users other than the default admin").containsExactly(alice);
		assertThat(sessionCount()).as("the sessions").isEqualTo(sessionsBefore);
	}

	@Test
	void loginGivesInvalidCredentialsAndMakesNoOpenCeliumUserWhenTheEmailIsTakenAndTheLdapPasswordIsWrong() {
		String asmithDn = directory.addAccount("asmith", "asmith@example.com", newPassword());
		UserDocument alice = storedUser(UserFixture.aUser("alice", newPassword())
			.withEmail("asmith@example.com")
			.storeIn(tenantRunner, documents)
			.id());

		MvcTestResult login = LoginRequests.logIn(mvc, "asmith", newPassword());

		assertWrongNameOrPassword(login);
		assertThat(directory.binds()).as("the binds at the LDAP directory").contains(Bind.of(asmithDn, false));
		assertThat(newUsers()).as("the OpenCelium users other than the default admin").containsExactly(alice);
	}

	/**
	 * Spring Security builds a global authentication manager from an authentication provider bean of the context. Only
	 * the login strategies of the login service may log a person in, so the context has no such bean.
	 */
	@Test
	void getBeanNamesForTypeGivesNoAuthenticationProviderWhenTheModeIsSelfHost() {
		assertThat(context.getBeanNamesForType(AuthenticationProvider.class))
			.as("the authentication provider beans of the context")
			.isEmpty();
	}

	/** A login that the case needs before its step; the assertion fails when it gets no session. */
	private MvcTestResult logInCorrectly(String name, String password) {
		MvcTestResult login = LoginRequests.logIn(mvc, name, password);
		assertThat(login).as("the LDAP login before the step of the case").hasStatusOk();
		return login;
	}

	/** A login with a JSON body that the mapper writes, so that a name with a backslash or a quote stays as it is. */
	private MvcTestResult logInWithAnyText(String name, String password) {
		return mvc.post().uri(LoginRequests.LOGIN_PATH).contentType(MediaType.APPLICATION_JSON)
			.content(JSON.writeValueAsString(Map.of("username", name, "password", password)))
			.exchange();
	}

	/** The response of a wrong name or password: the same body as for a name that no OpenCelium user has. */
	private void assertWrongNameOrPassword(MvcTestResult login) {
		LoginRequests.assertProblem(login, HttpStatus.UNAUTHORIZED, "invalid-credentials");
		assertThat(LoginRequests.bodyOf(login)).as("the body of the response").isEqualTo(wrongNameBody);
	}

	/** The response shows no part of the server URL: not the URL, not the address and not the port. */
	private static void assertNoServerUrl(MvcTestResult response, String serverUrl) {
		assertThat(LoginRequests.bodyOf(response)).as("the body of the response")
			.doesNotContain(serverUrl)
			.doesNotContain("127.0.0.1")
			.doesNotContain(String.valueOf(URI.create(serverUrl).getPort()));
	}

	/** The ID of the OpenCelium user that the session JWT of the response names. */
	private static String subjectOf(MvcTestResult login) {
		try {
			return SignedJWT.parse(LoginRequests.sessionJwtOf(login)).getJWTClaimsSet().getSubject();
		}
		catch (ParseException ex) {
			throw new AssertionError("The session JWT of the response is not a signed JWT.", ex);
		}
	}

	private UserDocument theDefaultAdmin() {
		UserDocument admin = mongo.findOne(new Query(where("username").is(ADMIN)), UserDocument.class);
		assertThat(admin).as("the default admin").isNotNull();
		return admin;
	}

	private UserDocument theOnlyNewUser() {
		List<UserDocument> users = mongo.find(new Query(where("username").ne(ADMIN)), UserDocument.class);
		assertThat(users).as("the OpenCelium users other than the default admin").hasSize(1);
		return users.getFirst();
	}

	private long newUserCount() {
		return mongo.count(new Query(where("username").ne(ADMIN)), UserDocument.class);
	}

	/** The stored user documents other than the default admin. */
	private List<UserDocument> newUsers() {
		return mongo.find(new Query(where("username").ne(ADMIN)), UserDocument.class);
	}

	/** The stored user document of the ID; the assertion fails when the users collection has none. */
	private UserDocument storedUser(String id) {
		UserDocument stored = mongo.findById(id, UserDocument.class);
		assertThat(stored).as("the stored OpenCelium user").isNotNull();
		return stored;
	}

	/** Locks the OpenCelium user of the username in the users collection, as an admin does. */
	private void lock(String username) {
		long changed = mongo.updateFirst(new Query(where("username").is(username)), new Update().set("locked", true),
				UserDocument.class).getModifiedCount();
		assertThat(changed).as("the locked OpenCelium users").isOne();
	}

	private long sessionCount() {
		return mongo.getCollection("sessions").countDocuments();
	}

	/** Saves the LDAP configuration with a user search filter that finds an LDAP account by its uid or by its cn. */
	private void saveTheUidOrCnFilter() {
		Map<String, Object> uidOrCn = LdapRequests.directory(directory, bindPassword);
		uidOrCn.put("user-search-filter", "(|(uid={0})(cn={0}))");
		LdapRequests.save(mvc, uidOrCn);
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newPassword() {
		return UUID.randomUUID().toString();
	}

	/** A new name that no OpenCelium user and no LDAP account has. */
	private static String newName() {
		return "nobody-" + UUID.randomUUID();
	}

}
