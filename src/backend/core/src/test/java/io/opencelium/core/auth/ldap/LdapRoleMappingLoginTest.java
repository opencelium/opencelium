package io.opencelium.core.auth.ldap;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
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
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * An LDAP login with role mapping sets the roles of the OpenCelium user from the groups of the LDAP account: the roles
 * of the mapped groups, and no other role. 2 groups with different roles give the 2 roles. The first login, which makes
 * the OpenCelium user, applies the role mapping too, and each later login applies it again: it removes each role that
 * no mapped group gives, also a role that an admin gave, and adds the role of a new group. A person without a mapped
 * group gets only {@code MEMBER}, and with 0 groups core writes 1 warning line with the user ID to the application log.
 * The session JWT of the login has the stored roles.
 * <p>
 * A group of the role map is the group of the LDAP directory with the same entry: upper case and lower case of the
 * ASCII letters, and the whitespace around a comma, make no difference; a lookalike non-ASCII letter does. A DN of an
 * LDAP account with the special characters of an LDAP filter finds the groups of that LDAP account. When a login
 * changes the roles of an OpenCelium user, core writes 1 log line
 * with the user ID and the new roles. No response and no log line of a login shows a group of the person, and neither
 * the stored user document nor a stored session holds one.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user and a new fake LDAP directory, whose saved LDAP
 * configuration maps 1 group to {@code ADMIN} and 1 group to {@code MEMBER}. The names of the groups and of the
 * LDAP accounts are new and random, so that their absence in the log means something. The tests read the roles of a
 * session JWT with {@code GET /api/auth/me}.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LdapRoleMappingLoginTest {

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LdapRoleMappingLoginTest.class, () -> dataDir);
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final String bindPassword = newSecret();

	/** The group that the role map maps to {@code ADMIN}. */
	private final String adminsCn = newName("admins");

	/** The group that the role map maps to {@code MEMBER}. */
	private final String staffCn = newName("staff");

	/** A group that the role map does not name. */
	private final String visitorsCn = newName("visitors");

	private FakeLdapDirectory directory;

	@BeforeEach
	void saveTheLdapConfigurationWithRoleMappingWithoutASessionOrAnotherUser() {
		mongo.getCollection("settings").deleteMany(new Document());
		mongo.getCollection("secrets").deleteMany(new Document());
		mongo.remove(new Query(where("username").ne(SetupContext.DEFAULT_ADMIN_USERNAME)), UserDocument.class);
		directory = new FakeLdapDirectory(LdapRequests.BIND_DN, bindPassword);
		saveRoleMap(groupDn(adminsCn), groupDn(staffCn));
		mongo.getCollection("sessions").deleteMany(new Document());
	}

	@AfterEach
	void stopTheLdapDirectory() {
		directory.close();
	}

	@Test
	void loginGivesTheNewOpenCeliumUserTheRolesOfItsTwoMappedGroupsWhenItLogsInTheFirstTime(CapturedOutput output) {
		Account jdoe = newAccount();
		directory.addGroup(adminsCn, jdoe.dn());
		directory.addGroup(staffCn, jdoe.dn());
		directory.addGroup(visitorsCn, jdoe.dn());
		int start = output.getAll().length();

		MvcTestResult login = LoginRequests.logIn(mvc, jdoe.username(), jdoe.password());

		assertThat(login).as("the first LDAP login").hasStatusOk();
		MvcTestResult me = LoginRequests.me(mvc, LoginRequests.sessionJwtOf(login));
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactlyInAnyOrder("ADMIN", "MEMBER");
		assertThat(storedRoles(userIdOf(me))).as("the stored roles").containsExactlyInAnyOrder("ADMIN", "MEMBER");
		assertNoGroupIn(LoginRequests.bodyOf(login) + LoginRequests.bodyOf(me), "the responses");
		assertNoGroupIn(output.getAll().substring(start), "the log of the login");
		Document storedUser = mongo.findById(userIdOf(me), Document.class, mongo.getCollectionName(UserDocument.class));
		assertThat(storedUser).as("the stored user document").isNotNull();
		assertNoGroupIn(storedUser.toJson(), "the stored user document");
		List<Document> sessions = mongo.getCollection("sessions").find().into(new ArrayList<>());
		assertThat(sessions).as("the stored sessions").isNotEmpty();
		sessions.forEach(session -> assertNoGroupIn(session.toJson(), "a stored session"));
	}

	@Test
	void loginRemovesEachOtherRoleAndWritesTheNewRolesWithTheUserIdWhenTheLdapOpenCeliumUserLogsInAgain(
			CapturedOutput output) {
		Account jdoe = newAccount();
		directory.addGroup(staffCn, jdoe.dn());
		String userId = userIdOf(LoginRequests.me(mvc, logIn(jdoe)));
		setStoredRoles(userId, Set.of("ADMIN", "MEMBER"));
		int start = output.getAll().length();

		MvcTestResult me = LoginRequests.me(mvc, logIn(jdoe));

		assertThat(userIdOf(me)).as("the OpenCelium user of the second login").isEqualTo(userId);
		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("MEMBER");
		assertThat(storedRoles(userId)).as("the stored roles").containsExactly("MEMBER");
		String log = output.getAll().substring(start);
		assertThat(log.lines().filter(line -> line.contains(userId)).toList())
			.as("the log lines of the second login with the user ID")
			.singleElement()
			.satisfies(line -> assertThat(line).contains("MEMBER"));
		assertNoGroupIn(log, "the log of the second login");
	}

	@Test
	void loginAddsTheRoleOfANewMappedGroupAndWritesTheNewRolesWithTheUserIdWhenTheLdapOpenCeliumUserLogsInAgain(
			CapturedOutput output) {
		Account jdoe = newAccount();
		directory.addGroup(staffCn, jdoe.dn());
		String userId = userIdOf(LoginRequests.me(mvc, logIn(jdoe)));
		assertThat(storedRoles(userId)).as("the stored roles after the first login").containsExactly("MEMBER");
		directory.addGroup(adminsCn, jdoe.dn());
		int start = output.getAll().length();

		MvcTestResult me = LoginRequests.me(mvc, logIn(jdoe));

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactlyInAnyOrder("ADMIN", "MEMBER");
		assertThat(storedRoles(userId)).as("the stored roles").containsExactlyInAnyOrder("ADMIN", "MEMBER");
		String log = output.getAll().substring(start);
		assertThat(log.lines().filter(line -> line.contains(userId)).toList())
			.as("the log lines of the second login with the user ID")
			.singleElement()
			.satisfies(line -> assertThat(line).contains("ADMIN", "MEMBER"));
		assertNoGroupIn(log, "the log of the second login");
	}

	@Test
	void loginGivesTheRoleWhenTheGroupOfTheRoleMapDiffersFromTheDnOfTheGroupInLetterCaseAndSpaces() {
		Account jdoe = newAccount();
		directory.addGroup(adminsCn, jdoe.dn());
		saveRoleMap("CN=" + adminsCn.toUpperCase(Locale.ROOT) + ", OU=Groups, DC=Example, DC=Com", groupDn(staffCn));

		MvcTestResult me = LoginRequests.me(mvc, logIn(jdoe));

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("ADMIN");
		assertThat(storedRoles(userIdOf(me))).as("the stored roles").containsExactly("ADMIN");
	}

	/**
	 * The group differs from the group that the role map maps to {@code ADMIN} only in the dotless i (U+0131), which a
	 * case conversion of Java turns into an ASCII letter. For the LDAP directory it is another group.
	 */
	@Test
	void loginGivesOnlyMemberWhenTheGroupOfThePersonDiffersFromTheMappedGroupInALookalikeLetter() {
		Account jdoe = newAccount();
		directory.addGroup("adm\u0131ns" + adminsCn.substring("admins".length()), jdoe.dn());

		MvcTestResult me = LoginRequests.me(mvc, logIn(jdoe));

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("MEMBER");
		assertThat(storedRoles(userIdOf(me))).as("the stored roles").containsExactly("MEMBER");
	}

	@Test
	void loginGivesTheRoleOfTheMappedGroupWhenTheDnOfTheLdapAccountHasLdapFilterCharacters() {
		String username = newName("special");
		String password = newSecret();
		String dn = directory.addAccount(username, "j*doe (ops) " + username, username + "@example.com", password);
		directory.addGroup(adminsCn, dn);
		directory.addGroup(staffCn, directory.addAccount(newName("other"), newName("other") + "@example.com",
				newSecret()));

		MvcTestResult me = LoginRequests.me(mvc, logIn(new Account(username, password, dn)));

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("ADMIN");
		assertThat(storedRoles(userIdOf(me))).as("the stored roles").containsExactly("ADMIN");
	}

	@Test
	void loginGivesOnlyMemberWhenNoGroupOfThePersonIsMapped() {
		Account jdoe = newAccount();
		directory.addGroup(visitorsCn, jdoe.dn());

		MvcTestResult first = LoginRequests.me(mvc, logIn(jdoe));
		String userId = userIdOf(first);
		setStoredRoles(userId, Set.of("ADMIN"));
		MvcTestResult second = LoginRequests.me(mvc, logIn(jdoe));

		assertThat(sessionRolesOf(first)).as("the roles of the session JWT of the first login")
			.containsExactly("MEMBER");
		assertThat(sessionRolesOf(second)).as("the roles of the session JWT of the second login")
			.containsExactly("MEMBER");
		assertThat(storedRoles(userId)).as("the stored roles").containsExactly("MEMBER");
	}

	@Test
	void loginGivesOnlyMemberAndWritesOneWarningWithTheUserIdWhenThePersonHasNoGroup(CapturedOutput output) {
		Account jdoe = newAccount();
		Account other = newAccount();
		directory.addGroup(adminsCn, other.dn());
		String userId = userIdOf(LoginRequests.me(mvc, logIn(jdoe)));
		setStoredRoles(userId, Set.of("ADMIN"));
		int start = output.getAll().length();

		MvcTestResult me = LoginRequests.me(mvc, logIn(jdoe));

		assertThat(sessionRolesOf(me)).as("the roles of the session JWT").containsExactly("MEMBER");
		assertThat(storedRoles(userId)).as("the stored roles").containsExactly("MEMBER");
		assertThat(output.getAll().substring(start).lines().filter(line -> line.contains(" WARN ")))
			.as("the warning lines of the second login")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(userId));
	}

	/**
	 * Saves the LDAP configuration of the fake LDAP directory with role mapping, as the default admin: the group
	 * search below {@link FakeLdapDirectory#GROUPS_DN}, and a role map that maps the first group to {@code ADMIN} and
	 * the second group to {@code MEMBER}.
	 */
	private void saveRoleMap(String adminGroup, String memberGroup) {
		LdapRequests.save(mvc,
				LdapRequests.withRoleMapping(LdapRequests.directory(directory, bindPassword),
						LdapRequests.roleMapItem(adminGroup, "ADMIN"), LdapRequests.roleMapItem(memberGroup, "MEMBER")));
	}

	/** A new LDAP account of the fake LDAP directory, with a random username and password. */
	private Account newAccount() {
		String username = newName("ldap");
		String password = newSecret();
		return new Account(username, password, directory.addAccount(username, username + "@example.com", password));
	}

	/** An LDAP login of the LDAP account on the login endpoint, which must succeed; gives its session JWT. */
	private String logIn(Account account) {
		MvcTestResult login = LoginRequests.logIn(mvc, account.username(), account.password());
		assertThat(login).as("the LDAP login of %s", account.username()).hasStatusOk();
		return LoginRequests.sessionJwtOf(login);
	}

	/** The text has no name and no DN of a group of the case, and not the group search base. */
	private void assertNoGroupIn(String text, String place) {
		assertThat(text).as(place)
			.doesNotContainIgnoringCase(adminsCn)
			.doesNotContainIgnoringCase(staffCn)
			.doesNotContainIgnoringCase(visitorsCn)
			.doesNotContainIgnoringCase(FakeLdapDirectory.GROUPS_DN);
	}

	/** Replaces the stored roles of the OpenCelium user, as an older login or an admin left them. */
	private void setStoredRoles(String userId, Set<String> roles) {
		mongo.updateFirst(new Query(where("_id").is(userId)), new Update().set("roles", List.copyOf(roles)),
				UserDocument.class);
	}

	private List<String> storedRoles(String userId) {
		UserDocument stored = mongo.findById(userId, UserDocument.class);
		assertThat(stored).as("the stored OpenCelium user").isNotNull();
		return List.copyOf(stored.roles());
	}

	/** The field {@code roles} of the response of {@code GET /api/auth/me}: the roles of the session JWT. */
	private static List<String> sessionRolesOf(MvcTestResult me) {
		assertThat(me).as("the read of the current OpenCelium user").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(me), "$.roles");
	}

	/** The field {@code id} of the response of {@code GET /api/auth/me}: the user ID of the session JWT. */
	private static String userIdOf(MvcTestResult me) {
		assertThat(me).as("the read of the current OpenCelium user").hasStatusOk();
		return JsonPath.read(LoginRequests.bodyOf(me), "$.id");
	}

	private static String groupDn(String cn) {
		return "cn=" + cn + "," + FakeLdapDirectory.GROUPS_DN;
	}

	/** A new random name with the prefix, which occurs nowhere else in the log. */
	private static String newName(String prefix) {
		return prefix + "-" + UUID.randomUUID().toString().substring(0, 13);
	}

	/** A new random password, so that no password is fixed in the code. */
	private static String newSecret() {
		return UUID.randomUUID().toString();
	}

	/**
	 * An LDAP account of a case.
	 *
	 * @param dn the DN of the LDAP account, as the fake LDAP directory gives it
	 */
	private record Account(String username, String password, String dn) {

	}

}
