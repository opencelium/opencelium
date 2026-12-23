package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import com.mongodb.client.model.Filters;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.authz.Roles;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.UserRequests.EMAIL;
import static io.opencelium.core.testsupport.UserRequests.ERRORS;
import static io.opencelium.core.testsupport.UserRequests.ICON;
import static io.opencelium.core.testsupport.UserRequests.ID;
import static io.opencelium.core.testsupport.UserRequests.LOCAL;
import static io.opencelium.core.testsupport.UserRequests.LOCKED;
import static io.opencelium.core.testsupport.UserRequests.LOGIN_STRATEGY;
import static io.opencelium.core.testsupport.UserRequests.PASSWORD;
import static io.opencelium.core.testsupport.UserRequests.ROLES;
import static io.opencelium.core.testsupport.UserRequests.TOTP_ON;
import static io.opencelium.core.testsupport.UserRequests.USERNAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The make of an OpenCelium user by an admin: the response has the status code 201, the user data of the new local
 * OpenCelium user and a generated password of 20 letters and digits, with the header {@code Cache-Control: no-store}.
 * The response of the make is the 1 response that shows the password: the list does not show it, and the user document
 * holds only a password hash. The new OpenCelium user logs in with the generated password. No log line shows the
 * password, and the make writes 1 log line at the level INFO that names the admin and the new OpenCelium user by user
 * ID, without a username, an email or a password.
 * <p>
 * The body has the field {@code username}, and as options the fields {@code email} and {@code roles}. Without the
 * field {@code roles} the new OpenCelium user gets the role {@code MEMBER}; an empty list gives no role, and the list
 * {@code ["ADMIN"]} gives the role {@code ADMIN} only. Without an email, or with the email {@code null}, the new
 * OpenCelium user has no email. Core keeps an email in lower case.
 * <p>
 * A username or an email in use gets the status code 409, and core makes no user. A username that another OpenCelium
 * user of the tenant has as its username, or as its email in any letter case, gets {@code username-taken}. An email
 * that another OpenCelium user of the tenant has as its email in any letter case, or as its username, gets
 * {@code email-taken}. An OpenCelium user of another tenant does not count.
 * <p>
 * A body field that breaks its rule gets 400 {@code invalid-user}, and core makes no user. The field {@code errors} has
 * 1 item, with the name of the field in {@code field} and a fixed problem code in {@code problem}: {@code missing-field}
 * for a body without a username or with the username {@code null}, {@code outside-limits} for a username with no
 * character or with more than 100, {@code whitespace} and {@code control-character} for a username with such a
 * character, {@code unknown-role} for a role that core does not have, and {@code wrong-form} for an email that does not
 * have the form of an email, also an empty or a blank email. A body that is not 1 JSON object, also {@code []} and
 * {@code null}, and a body of more than 8 KiB get 400 {@code bad-request}, and core makes no user; a body of exactly
 * 8 KiB is read.
 * <p>
 * The make needs the rule "tenant admin" with the stored sender: a sender with the role {@code MEMBER} only, and a
 * sender whose stored user was locked after its login, get 403 {@code access-denied}; a sender that the database does
 * not hold any more gets 401 without a body. None of them makes a user. The permission comes before the read of the
 * body, so a sender with the role {@code MEMBER} only gets 403 also with a body of more than 8 KiB.
 * <p>
 * Each body has a username and an email that no other case uses, unless the case names a value in use. Each case
 * starts with the default admin as the only OpenCelium user, and logs in its own admin. An OpenCelium
 * user of another tenant is written with the plain template: in the self-host mode the tenant runner runs no other
 * tenant.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class UserMakeIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String OTHER_TENANT = "tenant-a";

	/** The fields of the user document that a case reads or changes. */
	private static final String STORED_USERNAME = "username";

	private static final String STORED_EMAIL = "email";

	private static final String STORED_LOCKED = "locked";

	private static final String USERS = "users";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String USERNAME_TAKEN = "username-taken";

	private static final String EMAIL_TAKEN = "email-taken";

	private static final String INVALID_USER = "invalid-user";

	private static final String BAD_REQUEST = "bad-request";

	/** The largest body of a make, in bytes. */
	private static final int MAX_BODY_BYTES = 8 * 1024;

	/** The field of an item of {@code errors} that names the field of the body. */
	private static final String ERROR_FIELD = "field";

	/** The field of an item of {@code errors} that gives the problem code of the field. */
	private static final String ERROR_PROBLEM = "problem";

	private static final String MISSING_FIELD = "missing-field";

	private static final String OUTSIDE_LIMITS = "outside-limits";

	private static final String WHITESPACE = "whitespace";

	private static final String CONTROL_CHARACTER = "control-character";

	private static final String UNKNOWN_ROLE = "unknown-role";

	private static final String WRONG_FORM = "wrong-form";

	private static final String GENERATED_PASSWORD = "[A-Za-z0-9]{20}";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UserMakeIntegrationTest.class, () -> dataDir);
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
	void keepOnlyTheDefaultAdmin() {
		mongo.remove(new Query(where(STORED_USERNAME).ne(DEFAULT_ADMIN)), UserDocument.class);
	}

	@Test
	void makeGivesStatus201WithTheUserDataAndAGeneratedPasswordWhenAnAdminMakesAUser() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("kim");
		String email = newEmail();

		MvcTestResult make = make(admin, username, email);

		assertThat(make).hasStatus(HttpStatus.CREATED);
		String userId = UserRequests.userIdOf(make);
		Map<String, Object> fields = UserRequests.fieldsOf(make);
		assertThat(fields).as("the user data of the new user")
			.containsEntry(USERNAME, username)
			.containsEntry(EMAIL, email)
			.containsEntry(LOCKED, false)
			.containsEntry(TOTP_ON, false)
			.containsEntry(LOGIN_STRATEGY, LOCAL)
			.containsEntry(ICON, null);
		assertThat(UserRequests.passwordOf(make)).as("the generated password").matches(GENERATED_PASSWORD);
		UserDocument stored = storedUser(userId);
		assertThat(stored.username()).as("the stored username").isEqualTo(username);
		assertThat(stored.email()).as("the stored email").isEqualTo(email);
		assertThat(stored.locked()).as("the stored lock state").isFalse();
		assertThat(stored.isLocal()).as("a stored local user").isTrue();
	}

	@Test
	void makeGivesTheRoleMemberWhenTheBodyNamesNoRole() {
		LoggedInUser admin = logInANewAdmin();

		MvcTestResult make = make(admin, newUsername("lou"), newEmail());

		assertThat(make).hasStatus(HttpStatus.CREATED);
		assertRoles(make, Roles.MEMBER);
	}

	@Test
	void makeGivesTheRoleAdminOnlyWhenTheBodyNamesTheRoleAdmin() {
		LoggedInUser admin = logInANewAdmin();

		MvcTestResult make = make(admin, body(newUsername("abe"), newEmail(), List.of(Roles.ADMIN)));

		assertThat(make).hasStatus(HttpStatus.CREATED);
		assertRoles(make, Roles.ADMIN);
	}

	@Test
	void makeGivesAUserWithoutARoleWhenTheBodyNamesAnEmptyListOfRoles() {
		LoggedInUser admin = logInANewAdmin();

		MvcTestResult make = make(admin, body(newUsername("bea"), newEmail(), List.of()));

		assertThat(make).hasStatus(HttpStatus.CREATED);
		assertRoles(make);
	}

	@Test
	void makeGivesAUserWithoutAnEmailWhenTheBodyHasNoEmail() {
		LoggedInUser admin = logInANewAdmin();

		MvcTestResult make = UserRequests.make(mvc, admin.sessionJwt(),
				UserRequests.makeBody(newUsername("cid"), null));

		assertThat(make).hasStatus(HttpStatus.CREATED);
		assertThat(UserRequests.fieldsOf(make)).as("the user data of the new user").containsEntry(EMAIL, null);
		assertThat(storedUser(UserRequests.userIdOf(make)).email()).as("the stored email").isNull();
	}

	@Test
	void makeGivesAUserWithoutAnEmailWhenTheEmailIsNull() {
		LoggedInUser admin = logInANewAdmin();

		MvcTestResult make = make(admin, body(newUsername("dee"), null, null));

		assertThat(make).hasStatus(HttpStatus.CREATED);
		assertThat(UserRequests.fieldsOf(make)).as("the user data of the new user").containsEntry(EMAIL, null);
		assertThat(storedUser(UserRequests.userIdOf(make)).email()).as("the stored email").isNull();
	}

	@Test
	void makeGivesTheEmailInLowerCaseWhenTheBodyHasTheEmailInMixedCase() {
		LoggedInUser admin = logInANewAdmin();
		String mixedCase = "Eli." + newUsername("mail") + "@Example.COM";

		MvcTestResult make = make(admin, newUsername("eli"), mixedCase);

		assertThat(make).hasStatus(HttpStatus.CREATED);
		String lowerCase = mixedCase.toLowerCase(Locale.ROOT);
		assertThat(UserRequests.fieldsOf(make)).as("the user data of the new user").containsEntry(EMAIL, lowerCase);
		assertThat(storedUser(UserRequests.userIdOf(make)).email()).as("the stored email").isEqualTo(lowerCase);
	}

	@Test
	void makeGivesAPasswordWithWhichTheNewUserLogsInWhenItLogsInWithItsUsername() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("mia");
		MvcTestResult make = make(admin, username, newEmail());
		assertThat(make).hasStatus(HttpStatus.CREATED);

		MvcTestResult login = LoginRequests.logIn(mvc, username, UserRequests.passwordOf(make));

		assertThat(login).as("the login of the new user").hasStatusOk();
		MvcTestResult me = LoginRequests.me(mvc, LoginRequests.sessionJwtOf(login));
		assertThat(me).hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$." + ID).isEqualTo(UserRequests.userIdOf(make));
	}

	@Test
	void makeShowsThePasswordOnlyInItsOwnResponseWhenTheAdminListsTheUsersAfterIt() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("ned");
		MvcTestResult make = make(admin, username, newEmail());
		assertThat(make).hasStatus(HttpStatus.CREATED);
		String password = UserRequests.passwordOf(make);

		MvcTestResult list = UserRequests.list(mvc, admin.sessionJwt());

		assertThat(list).hasStatusOk();
		assertThat(list).bodyText().as("the body of the list").doesNotContain(password);
		assertThat(UserRequests.itemsOf(list)).as("the items of the list")
			.allSatisfy(item -> assertThat(item).doesNotContainKey(PASSWORD));
		Document stored = mongo.getCollection(USERS).find(Filters.eq(STORED_USERNAME, username)).first();
		assertThat(stored).as("the user document of the new user").isNotNull();
		assertThat(stored.toJson()).as("the user document of the new user").doesNotContain(password);
	}

	@Test
	void makeGivesTheHeaderCacheControlNoStoreWhenTheResponseHasTheGeneratedPassword() {
		LoggedInUser admin = logInANewAdmin();

		MvcTestResult make = make(admin, newUsername("ola"), newEmail());

		assertThat(make).hasStatus(HttpStatus.CREATED);
		assertThat(make.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL)).as("the header Cache-Control")
			.singleElement()
			.isEqualTo("no-store");
	}

	@Test
	void makeWritesNoPasswordToTheLogWhenItMakesAUserAndTheUserLogsIn(CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("pia");
		MvcTestResult make = make(admin, username, newEmail());
		assertThat(make).hasStatus(HttpStatus.CREATED);
		String password = UserRequests.passwordOf(make);

		assertThat(LoginRequests.logIn(mvc, username, password)).as("the login of the new user").hasStatusOk();

		assertThat(output.getAll()).as("the log").doesNotContain(password);
	}

	@Test
	void makeWritesOneInfoLineWithTheUserIdsOfTheAdminAndTheNewUserWhenItMakesAUser(CapturedOutput output) {
		String adminUsername = newUsername("admin");
		LoggedInUser admin = logInANewUser(adminUsername, Roles.ADMIN);
		String username = newUsername("quinn");
		String email = newEmail();
		int mark = output.getAll().length();

		MvcTestResult make = make(admin, username, email);

		assertThat(make).hasStatus(HttpStatus.CREATED);
		String userId = UserRequests.userIdOf(make);
		String password = UserRequests.passwordOf(make);
		List<String> lines = output.getAll().substring(mark).lines().filter(line -> line.contains(userId)).toList();
		assertThat(lines).as("the log lines with the user ID of the new user")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", admin.userId())
				.doesNotContain(username, email, adminUsername, password));
	}

	@Test
	void makeGivesStatus409UsernameTakenAndMakesNoUserWhenAnotherUserHasTheUsername() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("rosa");
		storeUser(username, newEmail());
		String email = newEmail();

		MvcTestResult make = make(admin, username, email);

		assertRefusedWithoutAPassword(make, HttpStatus.CONFLICT, USERNAME_TAKEN);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username").hasSize(1);
		assertThat(storedUsersWith(STORED_EMAIL, email)).as("the users with the email of the body").isEmpty();
	}

	@Test
	void makeGivesStatus409UsernameTakenAndMakesNoUserWhenAnotherUserHasTheUsernameAsItsEmail() {
		LoggedInUser admin = logInANewAdmin();
		String emailInUse = newEmail();
		storeUser(newUsername("sam"), emailInUse);
		String email = newEmail();

		MvcTestResult make = make(admin, emailInUse, email);

		assertRefusedWithoutAPassword(make, HttpStatus.CONFLICT, USERNAME_TAKEN);
		assertThat(storedUsersWith(STORED_USERNAME, emailInUse)).as("the users with the username of the body")
			.isEmpty();
		assertThat(storedUsersWith(STORED_EMAIL, email)).as("the users with the email of the body").isEmpty();
	}

	@Test
	void makeGivesStatus409UsernameTakenAndMakesNoUserWhenAnotherUserHasTheUsernameAsItsEmailInAnotherLetterCase() {
		LoggedInUser admin = logInANewAdmin();
		String emailInUse = newEmail();
		storeUser(newUsername("sid"), emailInUse);
		String username = emailInUse.toUpperCase(Locale.ROOT);
		String email = newEmail();

		MvcTestResult make = make(admin, username, email);

		assertRefusedWithoutAPassword(make, HttpStatus.CONFLICT, USERNAME_TAKEN);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
		assertThat(storedUsersWith(STORED_EMAIL, email)).as("the users with the email of the body").isEmpty();
	}

	@Test
	void makeGivesStatus409EmailTakenAndMakesNoUserWhenAnotherUserHasTheEmail() {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();
		storeUser(newUsername("tia"), email);
		String username = newUsername("uma");

		MvcTestResult make = make(admin, username, email);

		assertRefusedWithoutAPassword(make, HttpStatus.CONFLICT, EMAIL_TAKEN);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
		assertThat(storedUsersWith(STORED_EMAIL, email)).as("the users with the email").hasSize(1);
	}

	@Test
	void makeGivesStatus409EmailTakenAndMakesNoUserWhenAnotherUserHasTheEmailInAnotherLetterCase() {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();
		storeUser(newUsername("ted"), email);
		String username = newUsername("una");

		MvcTestResult make = make(admin, username, email.toUpperCase(Locale.ROOT));

		assertRefusedWithoutAPassword(make, HttpStatus.CONFLICT, EMAIL_TAKEN);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
		assertThat(storedUsersWith(STORED_EMAIL, email)).as("the users with the email").hasSize(1);
	}

	@Test
	void makeGivesStatus409EmailTakenAndMakesNoUserWhenAnotherUserHasTheEmailAsItsUsername() {
		LoggedInUser admin = logInANewAdmin();
		String usernameInUse = newEmail();
		storeUser(usernameInUse, null);
		String username = newUsername("vic");

		MvcTestResult make = make(admin, username, usernameInUse);

		assertRefusedWithoutAPassword(make, HttpStatus.CONFLICT, EMAIL_TAKEN);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
		assertThat(storedUsersWith(STORED_EMAIL, usernameInUse)).as("the users with the email of the body").isEmpty();
	}

	@Test
	void makeGivesStatus409EmailTakenAndMakesNoUserWhenAnotherUserHasTheEmailAsItsUsernameWithUpperCase() {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();
		storeUser(email.toUpperCase(Locale.ROOT), null);
		String username = newUsername("vera");

		MvcTestResult make = make(admin, username, email.toUpperCase(Locale.ROOT));

		assertRefusedWithoutAPassword(make, HttpStatus.CONFLICT, EMAIL_TAKEN);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
		assertThat(storedUsersWith(STORED_EMAIL, email)).as("the users with the email of the body").isEmpty();
	}

	@Test
	void makeGivesStatus201WhenAUserOfAnotherTenantHasTheUsernameAndTheEmail() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("wyn");
		String email = newEmail();
		UserDocument otherTenantUser = mongo.insert(new UserDocument(null, OTHER_TENANT, username, email, null,
				Set.of(Roles.MEMBER), false, Instant.now()));
		assertThat(otherTenantUser.id()).as("the ID of the OpenCelium user of the other tenant").isNotNull();

		MvcTestResult make = make(admin, username, email);

		assertThat(make).hasStatus(HttpStatus.CREATED);
		String userId = UserRequests.userIdOf(make);
		assertThat(userId).as("the user ID of the new user").isNotEqualTo(otherTenantUser.id());
		assertThat(storedUser(userId).tenantId()).as("the tenant of the new user")
			.isEqualTo(TenantId.SELF_HOST.value());
	}

	@ParameterizedTest
	@MethodSource("usernamesThatBreakTheUsernameRules")
	void makeGivesStatus400InvalidUserWithTheFieldUsernameWhenTheUsernameBreaksTheUsernameRules(String username,
			String problem) {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();

		MvcTestResult make = make(admin, username, email);

		assertInvalidField(make, USERNAME, problem);
		assertThat(storedUsersWith(STORED_EMAIL, email)).as("the users with the email of the body").isEmpty();
	}

	@Test
	void makeGivesStatus400InvalidUserWithTheFieldUsernameWhenTheBodyHasNoUsername() {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();

		MvcTestResult make = UserRequests.make(mvc, admin.sessionJwt(), UserRequests.makeBody(null, email));

		assertInvalidField(make, USERNAME, MISSING_FIELD);
		assertThat(storedUsersWith(STORED_EMAIL, email)).as("the users with the email of the body").isEmpty();
	}

	@Test
	void makeGivesStatus400InvalidUserWithTheFieldUsernameWhenTheUsernameIsNull() {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();

		MvcTestResult make = make(admin, body(null, email, null));

		assertInvalidField(make, USERNAME, MISSING_FIELD);
		assertThat(storedUsersWith(STORED_EMAIL, email)).as("the users with the email of the body").isEmpty();
	}

	@Test
	void makeGivesStatus400InvalidUserWithTheFieldRolesAndMakesNoUserWhenTheBodyNamesAnUnknownRole() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("xin");

		MvcTestResult make = make(admin, body(username, newEmail(), List.of("OWNER")));

		assertInvalidField(make, ROLES, UNKNOWN_ROLE);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "anna", "@example.com", "anna@", "anna@b@example.com", "", "   " })
	void makeGivesStatus400InvalidUserWithTheFieldEmailAndMakesNoUserWhenTheEmailHasNotTheFormOfAnEmail(String email) {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("yul");

		MvcTestResult make = make(admin, username, email);

		assertInvalidField(make, EMAIL, WRONG_FORM);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = { "username=anna", "{\"username\": \"anna\"", "[]", "null" })
	void makeGivesStatus400BadRequestAndMakesNoUserWhenTheBodyIsNotAJsonObject(String body) {
		LoggedInUser admin = logInANewAdmin();
		long usersBefore = mongo.count(new Query(), UserDocument.class);

		MvcTestResult make = make(admin, body);

		assertRefusedWithoutAPassword(make, HttpStatus.BAD_REQUEST, BAD_REQUEST);
		assertThat(mongo.count(new Query(), UserDocument.class)).as("the number of users").isEqualTo(usersBefore);
	}

	@Test
	void makeGivesStatus400BadRequestAndMakesNoUserWhenTheBodyHasMoreThan8KiB() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("zed");

		MvcTestResult make = make(admin, paddedTo(UserRequests.makeBody(username, newEmail()), MAX_BODY_BYTES + 1));

		assertRefusedWithoutAPassword(make, HttpStatus.BAD_REQUEST, BAD_REQUEST);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
	}

	@Test
	void makeGivesStatus201WhenTheBodyHasExactly8KiB() {
		LoggedInUser admin = logInANewAdmin();
		String username = newUsername("zoe");

		MvcTestResult make = make(admin, paddedTo(UserRequests.makeBody(username, newEmail()), MAX_BODY_BYTES));

		assertThat(make).hasStatus(HttpStatus.CREATED);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.hasSize(1);
	}

	@Test
	void makeGivesStatus403AccessDeniedAndMakesNoUserWhenTheSenderHasTheRoleMemberOnlyAndTheBodyHasMoreThan8KiB() {
		LoggedInUser member = logInANewUser(newUsername("member"), Roles.MEMBER);
		String username = newUsername("zia");

		MvcTestResult make = make(member, paddedTo(UserRequests.makeBody(username, newEmail()), MAX_BODY_BYTES + 1));

		assertRefusedWithoutAPassword(make, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
	}

	@Test
	void makeGivesStatus403AccessDeniedAndMakesNoUserWhenTheSenderHasTheRoleMemberOnly() {
		LoggedInUser member = logInANewUser(newUsername("member"), Roles.MEMBER);
		String username = newUsername("wes");

		MvcTestResult make = make(member, username, newEmail());

		assertRefusedWithoutAPassword(make, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
	}

	@Test
	void makeGivesStatus403AccessDeniedAndMakesNoUserWhenTheStoredSenderIsLockedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		UpdateResult locked = mongo.updateFirst(new Query(where("_id").is(admin.userId())),
				new Update().set(STORED_LOCKED, true), UserDocument.class);
		assertThat(locked.getMatchedCount()).as("the locked user documents").isEqualTo(1);
		String username = newUsername("xia");

		MvcTestResult make = make(admin, username, newEmail());

		assertRefusedWithoutAPassword(make, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
	}

	@Test
	void makeGivesStatus401WithoutABodyAndMakesNoUserWhenTheSenderWasDeletedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(admin.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);
		String username = newUsername("yan");

		MvcTestResult make = make(admin, username, newEmail());

		assertThat(make).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(make).bodyText().isEmpty();
		assertThat(storedUsersWith(STORED_USERNAME, username)).as("the users with the username of the body")
			.isEmpty();
	}

	/**
	 * The usernames that break the username rules, each with its problem code: a whitespace, no character, 101
	 * characters, and a control character.
	 */
	static Stream<Arguments> usernamesThatBreakTheUsernameRules() {
		return Stream.of(arguments("anna smith", WHITESPACE), arguments("", OUTSIDE_LIMITS),
				arguments("a".repeat(101), OUTSIDE_LIMITS), arguments("anna\u0007", CONTROL_CHARACTER));
	}

	/** A make with the username and the email and no roles, with the session JWT of the sender. */
	private MvcTestResult make(LoggedInUser sender, String username, String email) {
		return UserRequests.make(mvc, sender.sessionJwt(), UserRequests.makeBody(username, email));
	}

	/** A make with the body, with the session JWT of the sender. */
	private MvcTestResult make(LoggedInUser sender, String body) {
		return UserRequests.make(mvc, sender.sessionJwt(), body);
	}

	/**
	 * The JSON body of a make with the fields username and email, also with a JSON {@code null}, and the field roles.
	 *
	 * @param username the username; {@code null} for the value JSON {@code null}
	 * @param email    the email; {@code null} for the value JSON {@code null}
	 * @param roles    the roles as a JSON array; {@code null} for a body without the field
	 */
	private static String body(String username, String email, List<String> roles) {
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put(USERNAME, username);
		fields.put(EMAIL, email);
		if (roles != null) {
			fields.put(ROLES, roles);
		}
		return UserRequests.jsonBody(fields);
	}

	/**
	 * The JSON object with spaces before its last brace, so that its UTF-8 form has exactly the number of bytes. The
	 * spaces keep the JSON valid, so that only the size can refuse the body.
	 *
	 * @param json a JSON object of ASCII characters that ends with its last brace
	 */
	private static String paddedTo(String json, int bytes) {
		assertThat(json).as("a JSON object of ASCII characters").endsWith("}").matches("\\p{ASCII}*");
		assertThat(json.length()).as("the length of the JSON object").isLessThanOrEqualTo(bytes);
		return json.substring(0, json.length() - 1) + " ".repeat(bytes - json.length()) + "}";
	}

	/** The response and the stored user have exactly the roles; no role for an empty list. */
	private void assertRoles(MvcTestResult make, String... roles) {
		assertThat(UserRequests.fieldsOf(make).get(ROLES)).as("the roles of the response")
			.asInstanceOf(InstanceOfAssertFactories.LIST)
			.containsExactlyInAnyOrder((Object[]) roles);
		assertThat(storedUser(UserRequests.userIdOf(make)).roles()).as("the stored roles")
			.containsExactlyInAnyOrder(roles);
	}

	/** The response is the error in the problem-details form, and it shows no password. */
	private static void assertRefusedWithoutAPassword(MvcTestResult make, HttpStatus status, String code) {
		LoginRequests.assertProblem(make, status, code);
		assertThat(make).bodyJson().doesNotHavePath("$." + PASSWORD);
	}

	/**
	 * The response is {@code invalid-user} with 1 item in {@code errors}, which names the field of the body and its
	 * problem code.
	 */
	private static void assertInvalidField(MvcTestResult make, String field, String problem) {
		assertRefusedWithoutAPassword(make, HttpStatus.BAD_REQUEST, INVALID_USER);
		assertThat(make).bodyJson()
			.extractingPath("$." + ERRORS)
			.asArray()
			.singleElement()
			.asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
			.containsEntry(ERROR_FIELD, field)
			.containsEntry(ERROR_PROBLEM, problem);
	}

	/** The stored user document with the user ID. */
	private UserDocument storedUser(String userId) {
		UserDocument user = mongo.findOne(new Query(where("_id").is(userId)), UserDocument.class);
		assertThat(user).as("the stored user %s", userId).isNotNull();
		return user;
	}

	/** The stored user documents whose field has the value. */
	private List<UserDocument> storedUsersWith(String field, String value) {
		return mongo.find(new Query(where(field).is(value)), UserDocument.class);
	}

	/**
	 * Stores an OpenCelium user with the role {@code MEMBER} and a password that no other case uses.
	 *
	 * @param email the email, or {@code null} for an OpenCelium user without one
	 */
	private void storeUser(String username, String email) {
		UserFixture.aUser(username, newPassword())
			.withEmail(email)
			.withRoles(Roles.MEMBER)
			.storeIn(tenantRunner, documents);
	}

	/** Stores a new OpenCelium user with the role {@code ADMIN} and logs it in with the local login. */
	private LoggedInUser logInANewAdmin() {
		return logInANewUser(newUsername("admin"), Roles.ADMIN);
	}

	/**
	 * Stores a new OpenCelium user of the self-host tenant without an email and with a password that no other case
	 * uses, and logs it in with the local login.
	 */
	private LoggedInUser logInANewUser(String username, String... roles) {
		String password = newPassword();
		UserDocument user = UserFixture.aUser(username, password).withRoles(roles).storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of %s", username).hasStatusOk();
		return new LoggedInUser(user.id(), LoginRequests.sessionJwtOf(login));
	}

	/** A username that no other case uses, with the prefix. */
	private static String newUsername(String prefix) {
		return prefix + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
	}

	/** An email in lower case that no other case uses. */
	private static String newEmail() {
		return newUsername("mail") + "@example.com";
	}

	private static String newPassword() {
		return "Pw-" + UUID.randomUUID();
	}

}
