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
import java.util.regex.Pattern;
import java.util.stream.Stream;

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

import io.opencelium.core.authz.Roles;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.InvokerRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.InvokerFiles;
import io.opencelium.core.testsupport.fixture.TotpFixture;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.UserRequests.EMAIL;
import static io.opencelium.core.testsupport.UserRequests.ERRORS;
import static io.opencelium.core.testsupport.UserRequests.ID;
import static io.opencelium.core.testsupport.UserRequests.LOCKED;
import static io.opencelium.core.testsupport.UserRequests.ROLES;
import static io.opencelium.core.testsupport.UserRequests.USERNAME;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The change of an OpenCelium user by an admin: {@code PATCH /api/users/{id}} changes the email, the roles or the lock
 * state, and core keeps the change. The body names only the fields that change, each as an option; a field that the
 * body does not name keeps its value, and an empty object changes nothing. Core reads no other field of the body, the
 * same as the make: a body with only such fields, for example a username, is an empty object, and the username never
 * changes. The response has the status code 200 and the user data of the OpenCelium user with the new values, in the
 * form of an item of the list of the OpenCelium users. Core keeps an email in lower case, and the email {@code null}
 * removes the email.
 * <p>
 * The email of another OpenCelium user of the tenant, as its email in any letter case or as its username, gets 409
 * {@code email-taken}, and core changes nothing; the own email and the own username of the changed OpenCelium user are
 * not in use, and neither is an email of an OpenCelium user of another tenant. An unknown user ID, also a text that is
 * no user ID and the user ID of an OpenCelium user of another tenant, gets 404 {@code user-not-found}. A field that
 * breaks its rule gets 400 {@code invalid-user} with 1 item in {@code errors} for each such field: {@code wrong-form}
 * for an email, {@code unknown-role} for the roles, and {@code missing-field} for the roles or the lock state with the
 * value {@code null}. A body that is not 1 JSON object, a lock state that is not a JSON boolean, and a body of more than
 * 8 KiB get 400 {@code bad-request}; a body of exactly 8 KiB is read. A refusal changes nothing.
 * <p>
 * A lock ends each open TOTP login of the OpenCelium user: the TOTP challenge of a login before the lock gets 401
 * {@code totp-challenge-ended} also with a correct TOTP code, and starts no session. A changed role applies to the
 * session JWT of the OpenCelium user at the next refresh. The requests of an admin read
 * the sender from the database, so for them a removed role {@code ADMIN} and a lock apply at once. The change needs the
 * rule "tenant admin" with the stored sender: a sender with the role {@code MEMBER} only, and a sender whose stored user
 * was locked or lost the role {@code ADMIN} after its login, get 403 {@code access-denied}; a sender that the database
 * does not hold any more gets 401 without a body. The permission comes before the read of the body, so a sender with the
 * role {@code MEMBER} only gets 403 also with a body of more than 8 KiB. Each successful change writes 1 log line at the
 * level INFO that names the admin and the changed OpenCelium user by user ID and names only the changed fields, without
 * a username and an email; a refused change and a body without a field to change write no such line.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, and stores and logs in its own OpenCelium
 * users. The default admin stays an unlocked admin, so the last admin rule refuses no change of this class. An
 * OpenCelium user of another tenant is written with the plain template: in the self-host mode the tenant runner runs no
 * other tenant.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class UserChangeIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String OTHER_TENANT = "tenant-a";

	/** The fields of the user document that a case reads or changes. */
	private static final String STORED_USERNAME = "username";

	private static final String STORED_ROLES = "roles";

	private static final String STORED_LOCKED = "locked";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String EMAIL_TAKEN = "email-taken";

	private static final String USER_NOT_FOUND = "user-not-found";

	private static final String INVALID_USER = "invalid-user";

	private static final String BAD_REQUEST = "bad-request";

	private static final String USER_LOCKED = "user-locked";

	private static final String TOTP_CHALLENGE_ENDED = "totp-challenge-ended";

	private static final String SESSIONS = "sessions";

	/** The field of the session record with the user ID of the OpenCelium user of the session. */
	private static final String SESSION_USER_ID = "userId";

	/** A time step of the TOTP codes. */
	private static final long TIME_STEP_SECONDS = 30;

	/** The largest body of a change, in bytes. */
	private static final int MAX_BODY_BYTES = 8 * 1024;

	/** The field of an item of {@code errors} that names the field of the body. */
	private static final String ERROR_FIELD = "field";

	/** The field of an item of {@code errors} that gives the problem code of the field. */
	private static final String ERROR_PROBLEM = "problem";

	private static final String MISSING_FIELD = "missing-field";

	private static final String UNKNOWN_ROLE = "unknown-role";

	private static final String WRONG_FORM = "wrong-form";

	/** A field of the body that no endpoint of the OpenCelium users reads. */
	private static final String OTHER_FIELD = "other";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UserChangeIntegrationTest.class, () -> dataDir);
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
	void changeGivesStatus200WithTheUserDataOfTheListWhenAnAdminChangesTheEmail() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("kim", newEmail(), Roles.MEMBER);
		String mixedCase = "Kim." + newUsername("mail") + "@Example.COM";
		String lowerCase = mixedCase.toLowerCase(Locale.ROOT);

		MvcTestResult change = change(admin, user, fields(EMAIL, mixedCase));

		assertThat(change).hasStatusOk();
		Map<String, Object> fields = UserRequests.fieldsOf(change);
		assertThat(fields).as("the user data of the response").containsEntry(ID, user.id()).containsEntry(EMAIL,
				lowerCase);
		assertThat(fields).as("the user data of the response").isEqualTo(listItemOf(admin, user));
		assertThat(storedUser(user).email()).as("the stored email").isEqualTo(lowerCase);
	}

	@Test
	void changeRemovesTheEmailWhenTheEmailIsNull() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("lea", newEmail(), Roles.MEMBER);

		MvcTestResult change = change(admin, user, fields(EMAIL, null));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change)).as("the user data of the response").containsEntry(EMAIL, null);
		assertThat(storedUser(user).email()).as("the stored email").isNull();
	}

	@Test
	void changeGivesStatus200WhenTheEmailIsTheOwnEmailOfTheUserInAnotherLetterCase() {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();
		Account user = storeAccount("max", email, Roles.MEMBER);

		MvcTestResult change = change(admin, user, fields(EMAIL, email.toUpperCase(Locale.ROOT)));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change)).as("the user data of the response").containsEntry(EMAIL, email);
		assertThat(storedUser(user).email()).as("the stored email").isEqualTo(email);
	}

	@Test
	void changeGivesStatus200WhenTheUserIdIsInUpperCaseAndTheEmailIsTheOwnEmailOfTheUser() {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();
		Account user = storeAccount("mia", email, Roles.MEMBER);

		MvcTestResult change = UserRequests.change(mvc, admin.sessionJwt(), user.id().toUpperCase(Locale.ROOT),
				fields(EMAIL, email, LOCKED, true));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change)).as("the user data of the response").containsEntry(ID, user.id());
		assertThat(storedUser(user).locked()).as("the stored lock state").isTrue();
	}

	@Test
	void changeGivesStatus200WhenTheEmailIsTheOwnUsernameOfTheUser() {
		LoggedInUser admin = logInANewAdmin();
		String usernameThatIsAnEmail = newEmail();
		Account user = storeAccountWithUsername(usernameThatIsAnEmail, null, Roles.MEMBER);

		MvcTestResult change = change(admin, user, fields(EMAIL, usernameThatIsAnEmail));

		assertThat(change).hasStatusOk();
		assertThat(storedUser(user).email()).as("the stored email").isEqualTo(usernameThatIsAnEmail);
	}

	@Test
	void changeGivesStatus409EmailTakenAndChangesNothingWhenAnotherUserHasTheEmailInAnotherLetterCase() {
		LoggedInUser admin = logInANewAdmin();
		String emailInUse = newEmail();
		storeAccount("ned", emailInUse, Roles.MEMBER);
		Account user = storeAccount("ora", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);

		MvcTestResult change = change(admin, user,
				fields(EMAIL, emailInUse.toUpperCase(Locale.ROOT), ROLES, List.of(Roles.ADMIN), LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, EMAIL_TAKEN);
		assertUnchanged(user, before);
	}

	@Test
	void changeGivesStatus409EmailTakenAndChangesNothingWhenAnotherUserHasTheEmailAsItsUsername() {
		LoggedInUser admin = logInANewAdmin();
		String usernameInUse = newEmail();
		storeAccountWithUsername(usernameInUse, null, Roles.MEMBER);
		Account user = storeAccount("pam", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);

		MvcTestResult change = change(admin, user, fields(EMAIL, usernameInUse, LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, EMAIL_TAKEN);
		assertUnchanged(user, before);
	}

	@Test
	void changeGivesStatus409EmailTakenAndChangesNothingWhenAnotherUserHasTheEmailAsItsUsernameWithUpperCase() {
		LoggedInUser admin = logInANewAdmin();
		String usernameInUse = newEmail().toUpperCase(Locale.ROOT);
		storeAccountWithUsername(usernameInUse, null, Roles.MEMBER);
		Account user = storeAccount("pia", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);

		MvcTestResult change = change(admin, user, fields(EMAIL, usernameInUse, LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, EMAIL_TAKEN);
		assertUnchanged(user, before);
	}

	@Test
	void changeGivesStatus200AndKeepsTheEmailWhenOnlyAUserOfAnotherTenantHasTheEmail() {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();
		UserDocument otherTenantUser = mongo.insert(new UserDocument(null, OTHER_TENANT, newUsername("pat"), email, null,
				Set.of(Roles.MEMBER), false, Instant.now()));
		assertThat(otherTenantUser.id()).as("the ID of the OpenCelium user of the other tenant").isNotNull();
		Account user = storeAccount("pip", newEmail(), Roles.MEMBER);

		MvcTestResult change = change(admin, user, fields(EMAIL, email));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change)).as("the user data of the response").containsEntry(EMAIL, email);
		assertThat(storedUser(user).email()).as("the stored email").isEqualTo(email);
	}

	@Test
	void changeGivesTheRolesInAlphabeticalOrderAndKeepsThemWhenTheBodyHasRoles() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("quy", newEmail(), Roles.MEMBER);

		MvcTestResult change = change(admin, user, fields(ROLES, List.of(Roles.MEMBER, Roles.ADMIN)));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change).get(ROLES)).as("the roles of the response")
			.asInstanceOf(InstanceOfAssertFactories.LIST)
			.containsExactly(Roles.ADMIN, Roles.MEMBER);
		assertThat(storedUser(user).roles()).as("the stored roles").containsExactlyInAnyOrder(Roles.ADMIN, Roles.MEMBER);
	}

	@Test
	void changeRemovesEachRoleWhenTheRolesAreAnEmptyList() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("ray", newEmail(), Roles.ADMIN, Roles.MEMBER);

		MvcTestResult change = change(admin, user, fields(ROLES, List.of()));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change).get(ROLES)).as("the roles of the response")
			.asInstanceOf(InstanceOfAssertFactories.LIST)
			.isEmpty();
		assertThat(storedUser(user).roles()).as("the stored roles").isEmpty();
	}

	@Test
	void changeLocksTheUserSoThatItsLoginGetsUserLockedWhenLockedIsTrue() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("sue", newEmail(), Roles.MEMBER);

		MvcTestResult change = change(admin, user, fields(LOCKED, true));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change)).as("the user data of the response").containsEntry(LOCKED, true);
		assertThat(storedUser(user).locked()).as("the stored lock state").isTrue();
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, user.username(), user.password()), HttpStatus.FORBIDDEN,
				USER_LOCKED);
	}

	/**
	 * The TOTP code of the case is the code of the time step after the one of the confirmation: core did not accept it
	 * yet, and it is in the window of core also when the test crosses the end of a time step. After an unlock, the TOTP
	 * login of a new login accepts it, so the refused TOTP login fails only because its TOTP challenge ended.
	 */
	@Test
	void changeEndsEachOpenTotpLoginOfTheUserWhenTheChangeLocksTheUser() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("tia", newEmail(), Roles.MEMBER);
		String totpSecret = LoginRequests.turnOnTotpAndKeepTheSecret(mvc, logIn(user).sessionJwt(), Instant.now());
		String totpCode = TotpFixture.code(totpSecret, Instant.now().plusSeconds(TIME_STEP_SECONDS));
		String totpChallenge = totpChallengeOfALogin(user);
		assertThat(sessionsOf(user)).as("the session records of the user before the lock").isPositive();

		MvcTestResult change = change(admin, user, fields(LOCKED, true));

		assertThat(change).hasStatusOk();
		LoginRequests.assertProblem(LoginRequests.totpLogin(mvc, totpChallenge, totpCode), HttpStatus.UNAUTHORIZED,
				TOTP_CHALLENGE_ENDED);
		assertThat(sessionsOf(user)).as("the session records of the user after the lock").isZero();
		assertThat(change(admin, user, fields(LOCKED, false))).as("the unlock of the user").hasStatusOk();
		assertThat(LoginRequests.totpLogin(mvc, totpChallengeOfALogin(user), totpCode))
			.as("the TOTP login of a login after the unlock with the same TOTP code")
			.hasStatusOk();
	}

	@Test
	void changeUnlocksTheUserSoThatItLogsInWhenLockedIsFalse() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeLockedAccount("tom", Roles.MEMBER);

		MvcTestResult change = change(admin, user, fields(LOCKED, false));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change)).as("the user data of the response").containsEntry(LOCKED, false);
		assertThat(storedUser(user).locked()).as("the stored lock state").isFalse();
		assertThat(LoginRequests.logIn(mvc, user.username(), user.password())).as("the login of the unlocked user")
			.hasStatusOk();
	}

	@Test
	void changeKeepsTheEmailAndTheLockStateWhenTheBodyNamesOnlyTheRoles() {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();
		String username = newUsername("uma");
		UserDocument stored = UserFixture.aUser(username, newPassword())
			.withEmail(email)
			.withRoles(Roles.MEMBER)
			.locked()
			.storeIn(tenantRunner, documents);
		Account user = new Account(stored.id(), username, null, email);

		MvcTestResult change = change(admin, user, fields(ROLES, List.of(Roles.ADMIN)));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change)).as("the user data of the response")
			.containsEntry(EMAIL, email)
			.containsEntry(LOCKED, true);
		UserDocument after = storedUser(user);
		assertThat(after.email()).as("the stored email").isEqualTo(email);
		assertThat(after.locked()).as("the stored lock state").isTrue();
		assertThat(after.roles()).as("the stored roles").containsExactly(Roles.ADMIN);
	}

	@Test
	void changeGivesTheUnchangedUserDataWhenTheBodyIsAnEmptyObject() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("val", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);
		Map<String, Object> itemBefore = listItemOf(admin, user);

		MvcTestResult change = change(admin, user, "{}");

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change)).as("the user data of the response").isEqualTo(itemBefore);
		assertUnchanged(user, before);
	}

	/**
	 * Core reads only the email, the roles and the lock state of the body, as the make reads only its own fields, so a
	 * body with only other fields is an empty object: the username of an OpenCelium user does not change.
	 */
	@ParameterizedTest
	@ValueSource(strings = { USERNAME, OTHER_FIELD })
	void changeGivesTheUnchangedUserDataAndWritesNoChangeLineWhenTheBodyHasOnlyAFieldThatCoreDoesNotRead(
			String field, CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("van", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);
		Map<String, Object> itemBefore = listItemOf(admin, user);
		int mark = output.getAll().length();

		MvcTestResult change = change(admin, user, fields(field, newUsername("new")));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change)).as("the user data of the response").isEqualTo(itemBefore);
		assertThat(storedUser(user).username()).as("the stored username").isEqualTo(user.username());
		assertUnchanged(user, before);
		assertThat(linesWith(output, mark, user.id())).as("the log lines with the user ID of the user").isEmpty();
	}

	@Test
	void changeKeepsTheUsernameAndTheLockWhenTheBodyHasAUsernameAndTheLockState() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("wes", newEmail(), Roles.MEMBER);

		MvcTestResult change = change(admin, user, fields(USERNAME, newUsername("new"), LOCKED, true));

		assertThat(change).hasStatusOk();
		assertThat(UserRequests.fieldsOf(change)).as("the user data of the response")
			.containsEntry(USERNAME, user.username())
			.containsEntry(LOCKED, true);
		UserDocument after = storedUser(user);
		assertThat(after.username()).as("the stored username").isEqualTo(user.username());
		assertThat(after.locked()).as("the stored lock state").isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "0123456789abcdef01234567", "not-a-user-id" })
	void changeGivesStatus404UserNotFoundWhenNoUserOfTheTenantHasTheId(String userId) {
		LoggedInUser admin = logInANewAdmin();

		MvcTestResult change = UserRequests.change(mvc, admin.sessionJwt(), userId, fields(LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, USER_NOT_FOUND);
	}

	@Test
	void changeGivesStatus404UserNotFoundAndChangesNothingWhenTheUserIsOfAnotherTenant() {
		LoggedInUser admin = logInANewAdmin();
		String email = newEmail();
		UserDocument otherTenantUser = mongo.insert(new UserDocument(null, OTHER_TENANT, newUsername("wil"), email, null,
				Set.of(Roles.MEMBER), false, Instant.now()));

		MvcTestResult change = UserRequests.change(mvc, admin.sessionJwt(), otherTenantUser.id(),
				fields(EMAIL, newEmail(), ROLES, List.of(Roles.ADMIN), LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.NOT_FOUND, USER_NOT_FOUND);
		UserDocument after = mongo.findById(otherTenantUser.id(), UserDocument.class);
		assertThat(after).as("the user of the other tenant").isNotNull();
		assertThat(after.email()).as("the email of the user of the other tenant").isEqualTo(email);
		assertThat(after.roles()).as("the roles of the user of the other tenant").containsExactly(Roles.MEMBER);
		assertThat(after.locked()).as("the lock state of the user of the other tenant").isFalse();
	}

	@ParameterizedTest
	@MethodSource("fieldsThatBreakTheirRules")
	void changeGivesStatus400InvalidUserAndChangesNothingWhenAFieldBreaksItsRule(String field, Object value,
			String problem) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("xan", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);

		MvcTestResult change = change(admin, user, fields(field, value));

		assertInvalidFields(change, Map.of(field, problem));
		assertUnchanged(user, before);
	}

	@Test
	void changeGivesStatus400InvalidUserWithAnItemForEachFieldWhenTwoFieldsBreakTheirRules() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("yin", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);

		MvcTestResult change = change(admin, user, fields(EMAIL, "anna", ROLES, List.of("OWNER"), LOCKED, true));

		assertInvalidFields(change, Map.of(EMAIL, WRONG_FORM, ROLES, UNKNOWN_ROLE));
		assertUnchanged(user, before);
	}

	@ParameterizedTest
	@ValueSource(strings = { "\"yes\"", "\"true\"", "1", "{}" })
	void changeGivesStatus400BadRequestAndChangesNothingWhenLockedIsNoJsonBoolean(String locked) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("zak", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);

		MvcTestResult change = change(admin, user,
				"{\"" + EMAIL + "\": \"" + newEmail() + "\", \"" + LOCKED + "\": " + locked + "}");

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, BAD_REQUEST);
		assertUnchanged(user, before);
	}

	@ParameterizedTest
	@ValueSource(strings = { "locked=true", "{\"locked\": true", "[]", "null" })
	void changeGivesStatus400BadRequestAndChangesNothingWhenTheBodyIsNotAJsonObject(String body) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("abe", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);

		MvcTestResult change = change(admin, user, body);

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, BAD_REQUEST);
		assertUnchanged(user, before);
	}

	@Test
	void changeGivesStatus400BadRequestAndChangesNothingWhenTheBodyHasMoreThan8KiB() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("bea", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);

		MvcTestResult change = change(admin, user, paddedTo(fields(LOCKED, true), MAX_BODY_BYTES + 1));

		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, BAD_REQUEST);
		assertUnchanged(user, before);
	}

	@Test
	void changeGivesStatus200AndKeepsTheChangeWhenTheBodyHasExactly8KiB() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("bel", newEmail(), Roles.MEMBER);

		MvcTestResult change = change(admin, user, paddedTo(fields(LOCKED, true), MAX_BODY_BYTES));

		assertThat(change).hasStatusOk();
		assertThat(storedUser(user).locked()).as("the stored lock state").isTrue();
	}

	@Test
	void changeGivesStatus403AccessDeniedAndChangesNothingWhenTheSenderHasTheRoleMemberOnlyAndTheBodyHasMoreThan8KiB() {
		LoggedInUser member = logIn(storeAccount("ben", newEmail(), Roles.MEMBER));
		Account user = storeAccount("bix", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);

		MvcTestResult change = change(member, user, paddedTo(fields(LOCKED, true), MAX_BODY_BYTES + 1));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertUnchanged(user, before);
	}

	@Test
	void changeGivesStatus403AccessDeniedAndChangesNothingWhenTheSenderHasTheRoleMemberOnly() {
		Account memberAccount = storeAccount("cid", newEmail(), Roles.MEMBER);
		LoggedInUser member = logIn(memberAccount);
		Account user = storeAccount("dee", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);

		MvcTestResult change = change(member, user, fields(ROLES, List.of(Roles.ADMIN), LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertUnchanged(user, before);
	}

	@Test
	void changeGivesStatus403AccessDeniedAndChangesNothingWhenTheStoredSenderIsLockedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("dex", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);
		changeStoredUser(admin, new Update().set(STORED_LOCKED, true));
		assertSessionJwtHoldsTheAdminRole(admin);

		MvcTestResult change = change(admin, user, fields(ROLES, List.of(Roles.ADMIN), LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertUnchanged(user, before);
	}

	@Test
	void changeGivesStatus403AccessDeniedAndChangesNothingWhenTheStoredSenderLostTheRoleAdminAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("dia", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);
		changeStoredUser(admin, new Update().set(STORED_ROLES, List.of(Roles.MEMBER)));
		assertSessionJwtHoldsTheAdminRole(admin);

		MvcTestResult change = change(admin, user, fields(ROLES, List.of(Roles.ADMIN), LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertUnchanged(user, before);
	}

	@Test
	void changeGivesStatus401WithoutABodyAndChangesNothingWhenTheSenderWasDeletedAfterItsLogin() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("dom", newEmail(), Roles.MEMBER);
		UserDocument before = storedUser(user);
		DeleteResult deleted = mongo.remove(new Query(where("_id").is(admin.userId())), UserDocument.class);
		assertThat(deleted.getDeletedCount()).as("the deleted user documents").isEqualTo(1);

		MvcTestResult change = change(admin, user, fields(ROLES, List.of(Roles.ADMIN), LOCKED, true));

		assertThat(change).hasStatus(HttpStatus.UNAUTHORIZED)
			.headers()
			.hasHeaderSatisfying(HttpHeaders.WWW_AUTHENTICATE,
					values -> assertThat(values).singleElement().asString().startsWith("Bearer"));
		assertThat(change).bodyText().isEmpty();
		assertUnchanged(user, before);
	}

	@Test
	void changeKeepsTheRemovedRoleInTheSessionJwtUntilTheNextRefreshWhenAnAdminRemovesTheRoleMember() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("eli", newEmail(), Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);
		String oldSessionJwt = LoginRequests.sessionJwtOf(login);

		MvcTestResult change = change(admin, user, fields(ROLES, List.of()));

		assertThat(change).hasStatusOk();
		assertThat(LoginRequests.me(mvc, oldSessionJwt)).as("the current user of the old session JWT")
			.bodyJson()
			.extractingPath("$." + ROLES)
			.asArray()
			.containsExactly(Roles.MEMBER);
		MvcTestResult refresh = LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(login));
		assertThat(refresh).as("the refresh after the change").hasStatusOk();
		String newSessionJwt = LoginRequests.sessionJwtOf(refresh);
		assertThat(LoginRequests.me(mvc, newSessionJwt)).as("the current user of the new session JWT")
			.bodyJson()
			.extractingPath("$." + ROLES)
			.asArray()
			.isEmpty();
		LoginRequests.assertProblem(InvokerRequests.make(mvc, newSessionJwt, InvokerFiles.exampleJsonForm()),
				HttpStatus.FORBIDDEN, ACCESS_DENIED);
	}

	@Test
	void changeLetsTheUserListTheUsersAfterTheNextRefreshWhenAnAdminAddsTheRoleAdmin() {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("fin", newEmail(), Roles.MEMBER);
		MvcTestResult login = logInWithTokens(user);

		MvcTestResult change = change(admin, user, fields(ROLES, List.of(Roles.ADMIN, Roles.MEMBER)));

		assertThat(change).hasStatusOk();
		LoginRequests.assertProblem(UserRequests.list(mvc, LoginRequests.sessionJwtOf(login)), HttpStatus.FORBIDDEN,
				ACCESS_DENIED);
		MvcTestResult refresh = LoginRequests.refresh(mvc, LoginRequests.refreshTokenOf(login));
		assertThat(refresh).as("the refresh after the change").hasStatusOk();
		assertThat(UserRequests.list(mvc, LoginRequests.sessionJwtOf(refresh)))
			.as("the list with the new session JWT")
			.hasStatusOk();
	}

	@Test
	void changeRefusesTheRequestsOfAnAdminAtOnceWhenAnotherAdminRemovesItsRoleAdmin() {
		LoggedInUser admin = logInANewAdmin();
		Account otherAdminAccount = storeAccount("gil", newEmail(), Roles.ADMIN);
		LoggedInUser otherAdmin = logIn(otherAdminAccount);

		MvcTestResult change = change(admin, otherAdminAccount, fields(ROLES, List.of(Roles.MEMBER)));

		assertThat(change).hasStatusOk();
		LoginRequests.assertProblem(UserRequests.list(mvc, otherAdmin.sessionJwt()), HttpStatus.FORBIDDEN,
				ACCESS_DENIED);
	}

	@Test
	void changeRefusesTheRequestsOfAnAdminAtOnceWhenAnotherAdminLocksIt() {
		LoggedInUser admin = logInANewAdmin();
		Account otherAdminAccount = storeAccount("hob", newEmail(), Roles.ADMIN);
		LoggedInUser otherAdmin = logIn(otherAdminAccount);

		MvcTestResult change = change(admin, otherAdminAccount, fields(LOCKED, true));

		assertThat(change).hasStatusOk();
		LoginRequests.assertProblem(UserRequests.list(mvc, otherAdmin.sessionJwt()), HttpStatus.FORBIDDEN,
				ACCESS_DENIED);
	}

	@Test
	void changeWritesOneInfoLineWithTheUserIdsAndTheChangedFieldsWhenAnAdminChangesAUser(CapturedOutput output) {
		Account adminAccount = storeAccount("admin", newEmail(), Roles.ADMIN);
		LoggedInUser admin = logIn(adminAccount);
		Account user = storeAccount("ivy", newEmail(), Roles.MEMBER);
		String newEmail = newEmail();
		int mark = output.getAll().length();

		MvcTestResult change = change(admin, user, fields(EMAIL, newEmail, ROLES, List.of(Roles.ADMIN), LOCKED, true));

		assertThat(change).hasStatusOk();
		assertThat(linesWith(output, mark, user.id())).as("the log lines with the user ID of the changed user")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", admin.userId())
				.containsPattern(word(EMAIL))
				.containsPattern(word(ROLES))
				.containsPattern(word(LOCKED))
				.doesNotContain(user.username(), user.email(), newEmail, adminAccount.username(),
						adminAccount.email()));
	}

	/**
	 * The line names only the changed field. No other part of the line can hold the name of a field as a word by chance:
	 * a user ID has only hexadecimal digits, and the logger, the thread, the tenant and the application have other names.
	 */
	@Test
	void changeWritesOneInfoLineThatNamesOnlyTheLockStateWhenAnAdminChangesOnlyTheLockState(CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("jem", newEmail(), Roles.MEMBER);
		int mark = output.getAll().length();

		MvcTestResult change = change(admin, user, fields(LOCKED, true));

		assertThat(change).hasStatusOk();
		assertThat(linesWith(output, mark, user.id())).as("the log lines with the user ID of the changed user")
			.singleElement()
			.satisfies(line -> assertThat(line).contains(" INFO ", admin.userId())
				.containsPattern(word(LOCKED))
				.doesNotContainPattern(word(EMAIL))
				.doesNotContainPattern(word(ROLES)));
	}

	@Test
	void changeWritesNoChangeLineWhenItRefusesTheChange(CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		String emailInUse = newEmail();
		storeAccount("jon", emailInUse, Roles.MEMBER);
		Account user = storeAccount("kai", newEmail(), Roles.MEMBER);
		int mark = output.getAll().length();

		MvcTestResult taken = change(admin, user, fields(EMAIL, emailInUse, LOCKED, true));
		MvcTestResult invalid = change(admin, user, fields(ROLES, List.of("OWNER"), LOCKED, true));

		LoginRequests.assertProblem(taken, HttpStatus.CONFLICT, EMAIL_TAKEN);
		LoginRequests.assertProblem(invalid, HttpStatus.BAD_REQUEST, INVALID_USER);
		assertThat(linesWith(output, mark, user.id())).as("the log lines with the user ID of the user").isEmpty();
	}

	@Test
	void changeWritesNoChangeLineWhenTheBodyIsAnEmptyObject(CapturedOutput output) {
		LoggedInUser admin = logInANewAdmin();
		Account user = storeAccount("lia", newEmail(), Roles.MEMBER);
		int mark = output.getAll().length();

		MvcTestResult change = change(admin, user, "{}");

		assertThat(change).hasStatusOk();
		assertThat(linesWith(output, mark, user.id())).as("the log lines with the user ID of the user").isEmpty();
	}

	/**
	 * The fields of a body that break their rules, each with its value and its problem code: an email without the form
	 * of an email, an empty email, an unknown role, and the value {@code null} for the roles and for the lock state.
	 */
	static Stream<Arguments> fieldsThatBreakTheirRules() {
		return Stream.of(arguments(EMAIL, "anna", WRONG_FORM), arguments(EMAIL, "", WRONG_FORM),
				arguments(ROLES, List.of("OWNER"), UNKNOWN_ROLE), arguments(ROLES, null, MISSING_FIELD),
				arguments(LOCKED, null, MISSING_FIELD));
	}

	/** A change of the OpenCelium user with the body, with the session JWT of the sender. */
	private MvcTestResult change(LoggedInUser sender, Account user, String body) {
		return UserRequests.change(mvc, sender.sessionJwt(), user.id(), body);
	}

	/**
	 * The JSON object with the fields in their order: a name and its value, then the next name and its value. A value
	 * {@code null} is a JSON {@code null}, and a list is a JSON array.
	 */
	private static String fields(Object... namesAndValues) {
		Map<String, Object> fields = new LinkedHashMap<>();
		for (int i = 0; i < namesAndValues.length; i += 2) {
			fields.put((String) namesAndValues[i], namesAndValues[i + 1]);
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

	/** The response is {@code invalid-user} with exactly 1 item in {@code errors} for each field and its problem. */
	private static void assertInvalidFields(MvcTestResult change, Map<String, String> problems) {
		LoginRequests.assertProblem(change, HttpStatus.BAD_REQUEST, INVALID_USER);
		List<Map<String, Object>> items = problems.entrySet()
			.stream()
			.map(entry -> Map.<String, Object>of(ERROR_FIELD, entry.getKey(), ERROR_PROBLEM, entry.getValue()))
			.toList();
		assertThat(UserRequests.fieldsOf(change).get(ERRORS)).as("the field " + ERRORS)
			.asInstanceOf(InstanceOfAssertFactories.list(Object.class))
			.containsExactlyInAnyOrderElementsOf(items);
	}

	/** The stored email, roles and lock state of the OpenCelium user are those of the stored user before. */
	private void assertUnchanged(Account user, UserDocument before) {
		UserDocument after = storedUser(user);
		assertThat(after.email()).as("the stored email").isEqualTo(before.email());
		assertThat(after.roles()).as("the stored roles").isEqualTo(before.roles());
		assertThat(after.locked()).as("the stored lock state").isEqualTo(before.locked());
	}

	/** The number of the session records of the OpenCelium user. */
	private long sessionsOf(Account user) {
		return mongo.getCollection(SESSIONS).countDocuments(new Document(SESSION_USER_ID, user.id()));
	}

	/** The TOTP challenge of a login of the OpenCelium user with TOTP on and its password. */
	private String totpChallengeOfALogin(Account user) {
		MvcTestResult login = LoginRequests.logIn(mvc, user.username(), user.password());
		assertThat(login).as("the login of the user %s with the password", user.id()).hasStatusOk();
		return LoginRequests.totpChallengeOf(login);
	}

	/** The item of the OpenCelium user in the list of the OpenCelium users that the admin reads. */
	private Map<String, Object> listItemOf(LoggedInUser admin, Account user) {
		List<Map<String, Object>> items = UserRequests.itemsOf(UserRequests.list(mvc, admin.sessionJwt()));
		return items.stream()
			.filter(item -> user.id().equals(item.get(ID)))
			.findFirst()
			.orElseThrow(() -> new AssertionError("The list has no item of the user " + user.id() + "."));
	}

	/** The log lines after the mark that hold the text. */
	private static List<String> linesWith(CapturedOutput output, int mark, String text) {
		return output.getAll().substring(mark).lines().filter(line -> line.contains(text)).toList();
	}

	/** The name as a whole word, so that a longer word that holds the name does not count. */
	private static Pattern word(String name) {
		return Pattern.compile("\\b" + Pattern.quote(name) + "\\b");
	}

	/** Changes the user document of the sender after its login, as a change of another admin leaves it. */
	private void changeStoredUser(LoggedInUser sender, Update update) {
		UpdateResult result = mongo.updateFirst(new Query(where("_id").is(sender.userId())), update,
				UserDocument.class);
		assertThat(result.getMatchedCount()).as("the changed user documents").isEqualTo(1);
	}

	/** The session JWT of the sender still holds the role {@code ADMIN}, so only the stored sender can refuse it. */
	private void assertSessionJwtHoldsTheAdminRole(LoggedInUser sender) {
		MvcTestResult me = LoginRequests.me(mvc, sender.sessionJwt());
		assertThat(me).as("the read of the current user").hasStatusOk();
		assertThat(me).bodyJson().extractingPath("$." + ROLES).asArray().contains(Roles.ADMIN);
	}

	/** The stored user document of the OpenCelium user. */
	private UserDocument storedUser(Account user) {
		UserDocument stored = mongo.findById(user.id(), UserDocument.class);
		assertThat(stored).as("the stored user %s", user.id()).isNotNull();
		return stored;
	}

	/** Stores a new OpenCelium user with the role {@code ADMIN} and logs it in with the local login. */
	private LoggedInUser logInANewAdmin() {
		return logIn(storeAccount("admin", newEmail(), Roles.ADMIN));
	}

	/** A successful local login of the OpenCelium user. */
	private LoggedInUser logIn(Account account) {
		return new LoggedInUser(account.id(), LoginRequests.sessionJwtOf(logInWithTokens(account)));
	}

	/** A successful local login of the OpenCelium user, with the session JWT and the refresh token of its session. */
	private MvcTestResult logInWithTokens(Account account) {
		MvcTestResult login = LoginRequests.logIn(mvc, account.username(), account.password());
		assertThat(login).as("the login of the user %s", account.id()).hasStatusOk();
		return login;
	}

	/**
	 * Stores a local OpenCelium user of the self-host tenant that is not locked, with a username that no other case
	 * uses, the email and the roles.
	 *
	 * @param email the email in lower case, or {@code null} for an OpenCelium user without one
	 */
	private Account storeAccount(String prefix, String email, String... roles) {
		return storeAccountWithUsername(newUsername(prefix), email, roles);
	}

	/**
	 * Stores a local OpenCelium user of the self-host tenant that is not locked, with the username, the email and the
	 * roles, and a password that no other case uses.
	 *
	 * @param email the email in lower case, or {@code null} for an OpenCelium user without one
	 */
	private Account storeAccountWithUsername(String username, String email, String... roles) {
		String password = newPassword();
		UserDocument user = UserFixture.aUser(username, password)
			.withEmail(email)
			.withRoles(roles)
			.storeIn(tenantRunner, documents);
		return new Account(user.id(), username, password, email);
	}

	/** Stores a locked local OpenCelium user of the self-host tenant without an email. */
	private Account storeLockedAccount(String prefix, String... roles) {
		String username = newUsername(prefix);
		String password = newPassword();
		UserDocument user = UserFixture.aUser(username, password)
			.withRoles(roles)
			.locked()
			.storeIn(tenantRunner, documents);
		return new Account(user.id(), username, password, null);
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

	/**
	 * A stored local OpenCelium user.
	 *
	 * @param id       the user ID
	 * @param password the password, or {@code null} when the case does not log the user in
	 * @param email    the stored email in lower case, or {@code null} without an email
	 */
	private record Account(String id, String username, String password, String email) {

		@Override
		public String toString() {
			return "Account[id=" + id + "]";
		}

	}

}
