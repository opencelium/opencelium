package io.opencelium.core.user.store;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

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

import static io.opencelium.core.testsupport.UserRequests.EMAIL;
import static io.opencelium.core.testsupport.UserRequests.LOCKED;
import static io.opencelium.core.testsupport.UserRequests.ROLES;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The last admin rule of the change of an OpenCelium user: the tenant always keeps 1 unlocked OpenCelium user with the
 * role {@code ADMIN}. A lock of the last unlocked admin, and a change of the roles that removes {@code ADMIN} from the
 * last unlocked admin, get 409 {@code last-admin}, also when the admin changes itself, and core keeps no part of the
 * change, also not the other fields of the body. A locked admin and an unlocked OpenCelium user without {@code ADMIN} do
 * not count. While another unlocked admin remains, an admin locks itself or another admin, and removes {@code ADMIN} from
 * another admin. The last unlocked admin still changes its email and adds a role.
 * <p>
 * When the last 2 unlocked admins change themselves at the same time, so that each change alone keeps the rule but the
 * 2 changes together break it, 1 or 2 of them get 409 {@code last-admin}, never both 200, and at least 1 unlocked admin
 * remains. Core keeps a change with 200 and keeps no part of a change with 409. Each admin changes itself, so that the
 * change of the other admin cannot refuse its sender. A refusal writes no log line at the level INFO for the admin.
 * <p>
 * Each case starts with the default admin as the only OpenCelium user, and the case locks the default admin in its user
 * document, so that only the admins of the case count. Then the case stores and logs in its own OpenCelium users.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class LastAdminRuleIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	private static final String LAST_ADMIN = "last-admin";

	/** The fields of the user document that a case reads or changes. */
	private static final String STORED_USERNAME = "username";

	private static final String STORED_ROLES = "roles";

	private static final String STORED_LOCKED = "locked";

	/** How often a race case sends its 2 changes at the same time, each time from the same start. */
	private static final int ROUNDS = 5;

	/** The longest wait of a change at the start barrier, and of the test for the answer of a change. */
	private static final Duration TIMEOUT = Duration.ofSeconds(30);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, LastAdminRuleIntegrationTest.class, () -> dataDir);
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
	void keepOnlyTheDefaultAdminAndLockIt() {
		mongo.remove(new Query(where(STORED_USERNAME).ne(DEFAULT_ADMIN)), UserDocument.class);
		mongo.updateFirst(new Query(where(STORED_USERNAME).is(DEFAULT_ADMIN)), new Update().set(STORED_LOCKED, true),
				UserDocument.class);
	}

	@Test
	void changeGivesStatus409LastAdminAndKeepsTheAdminUnlockedWhenTheLastUnlockedAdminLocksItself() {
		LoggedInUser admin = logInANewUser("ada", Roles.ADMIN);
		storeLockedUser("bud", Roles.ADMIN);
		storeUser("cal", Roles.MEMBER);

		MvcTestResult change = change(admin, admin, fields(LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, LAST_ADMIN);
		assertThat(storedUser(admin).locked()).as("the stored lock state of the admin").isFalse();
		assertThat(UserRequests.list(mvc, admin.sessionJwt())).as("the list of the admin after the refusal")
			.hasStatusOk();
	}

	@Test
	void changeGivesStatus409LastAdminAndKeepsTheRoleAdminWhenTheLastUnlockedAdminRemovesItsRoleAdmin() {
		LoggedInUser admin = logInANewUser("dot", Roles.ADMIN);

		MvcTestResult change = change(admin, admin, fields(ROLES, List.of(Roles.MEMBER)));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, LAST_ADMIN);
		assertThat(storedUser(admin).roles()).as("the stored roles of the admin").containsExactly(Roles.ADMIN);
	}

	@Test
	void changeKeepsNoPartOfTheChangeWhenTheLastAdminRuleRefusesIt() {
		LoggedInUser admin = logInANewUser("eda", Roles.ADMIN);
		UserDocument before = storedUser(admin);

		MvcTestResult change = change(admin, admin,
				fields(EMAIL, newEmail(), ROLES, List.of(Roles.ADMIN, Roles.MEMBER), LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, LAST_ADMIN);
		UserDocument after = storedUser(admin);
		assertThat(after.email()).as("the stored email of the admin").isEqualTo(before.email());
		assertThat(after.roles()).as("the stored roles of the admin").isEqualTo(before.roles());
		assertThat(after.locked()).as("the stored lock state of the admin").isFalse();
	}

	@Test
	void changeGivesStatus409LastAdminWhenTheAdminLocksItselfAfterItLockedTheOtherAdmin() {
		LoggedInUser admin = logInANewUser("fox", Roles.ADMIN);
		LoggedInUser otherAdmin = logInANewUser("gem", Roles.ADMIN);

		MvcTestResult lockOfTheOther = change(admin, otherAdmin, fields(LOCKED, true));
		MvcTestResult lockOfItself = change(admin, admin, fields(LOCKED, true));

		assertThat(lockOfTheOther).as("the lock of the other admin").hasStatusOk();
		LoginRequests.assertProblem(lockOfItself, HttpStatus.CONFLICT, LAST_ADMIN);
		assertThat(storedUser(otherAdmin).locked()).as("the stored lock state of the other admin").isTrue();
		assertThat(storedUser(admin).locked()).as("the stored lock state of the admin").isFalse();
	}

	@Test
	void changeGivesStatus200WhenAnAdminLocksItselfAndAnotherUnlockedAdminRemains() {
		LoggedInUser admin = logInANewUser("hip", Roles.ADMIN);
		LoggedInUser otherAdmin = logInANewUser("ink", Roles.ADMIN);

		MvcTestResult change = change(admin, admin, fields(LOCKED, true));

		assertThat(change).hasStatusOk();
		assertThat(storedUser(admin).locked()).as("the stored lock state of the admin").isTrue();
		assertThat(UserRequests.list(mvc, otherAdmin.sessionJwt())).as("the list of the other admin").hasStatusOk();
	}

	@Test
	void changeGivesStatus200WhenAnAdminRemovesTheRoleAdminOfAnotherAdmin() {
		LoggedInUser admin = logInANewUser("jay", Roles.ADMIN);
		LoggedInUser otherAdmin = logInANewUser("kip", Roles.ADMIN);

		MvcTestResult change = change(admin, otherAdmin, fields(ROLES, List.of(Roles.MEMBER)));

		assertThat(change).hasStatusOk();
		assertThat(storedUser(otherAdmin).roles()).as("the stored roles of the other admin")
			.containsExactly(Roles.MEMBER);
	}

	@Test
	void changeGivesStatus200WhenTheLastUnlockedAdminChangesItsEmailAndAddsTheRoleMember() {
		LoggedInUser admin = logInANewUser("lux", Roles.ADMIN);
		String email = newEmail();

		MvcTestResult change = change(admin, admin,
				fields(EMAIL, email, ROLES, List.of(Roles.ADMIN, Roles.MEMBER), LOCKED, false));

		assertThat(change).hasStatusOk();
		UserDocument after = storedUser(admin);
		assertThat(after.email()).as("the stored email of the admin").isEqualTo(email);
		assertThat(after.roles()).as("the stored roles of the admin").containsExactlyInAnyOrder(Roles.ADMIN,
				Roles.MEMBER);
		assertThat(after.locked()).as("the stored lock state of the admin").isFalse();
	}

	@Test
	void changeWritesNoInfoLineWhenTheLastAdminRuleRefusesTheChange(CapturedOutput output) {
		LoggedInUser admin = logInANewUser("max", Roles.ADMIN);
		int mark = output.getAll().length();

		MvcTestResult change = change(admin, admin, fields(LOCKED, true));

		LoginRequests.assertProblem(change, HttpStatus.CONFLICT, LAST_ADMIN);
		assertThat(output.getAll().substring(mark).lines().filter(line -> line.contains(admin.userId())))
			.as("the log lines with the user ID of the admin")
			.noneSatisfy(line -> assertThat(line).contains(" INFO "));
	}

	@Test
	void changeLeavesAnUnlockedAdminWhenTheLastTwoUnlockedAdminsLockThemselvesAtTheSameTime() throws Exception {
		LoggedInUser first = logInANewUser("nia", Roles.ADMIN);
		LoggedInUser second = logInANewUser("oak", Roles.ADMIN);

		for (int round = 1; round <= ROUNDS; round++) {
			makeUnlockedAdmins(first, second);

			List<MvcTestResult> answers = atTheSameTime(
					() -> change(first, first, fields(LOCKED, true)),
					() -> change(second, second, fields(LOCKED, true)));

			assertOneOrTwoRefusals(answers, round);
			assertKept(answers.get(0), storedUser(first).locked(), "the lock of the first admin", round);
			assertKept(answers.get(1), storedUser(second).locked(), "the lock of the second admin", round);
			assertThat(unlockedAdmins()).as("the unlocked admins after round %d", round).isGreaterThanOrEqualTo(1);
		}
	}

	@Test
	void changeLeavesAnUnlockedAdminWhenOneLastAdminLocksItselfAndTheOtherRemovesItsRoleAdminAtTheSameTime()
			throws Exception {
		LoggedInUser first = logInANewUser("pia", Roles.ADMIN);
		LoggedInUser second = logInANewUser("quo", Roles.ADMIN);

		for (int round = 1; round <= ROUNDS; round++) {
			makeUnlockedAdmins(first, second);

			List<MvcTestResult> answers = atTheSameTime(
					() -> change(first, first, fields(LOCKED, true)),
					() -> change(second, second, fields(ROLES, List.of(Roles.MEMBER))));

			assertOneOrTwoRefusals(answers, round);
			assertKept(answers.get(0), storedUser(first).locked(), "the lock of the first admin", round);
			assertKept(answers.get(1), !storedUser(second).roles().contains(Roles.ADMIN),
					"the removal of the role ADMIN of the second admin", round);
			assertThat(unlockedAdmins()).as("the unlocked admins after round %d", round).isGreaterThanOrEqualTo(1);
		}
	}

	/** Each answer is 200 or 409 {@code last-admin}, and at least 1 is 409 {@code last-admin}. */
	private static void assertOneOrTwoRefusals(List<MvcTestResult> answers, int round) {
		for (MvcTestResult answer : answers) {
			if (answer.getResponse().getStatus() != HttpStatus.OK.value()) {
				LoginRequests.assertProblem(answer, HttpStatus.CONFLICT, LAST_ADMIN);
			}
		}
		assertThat(answers).as("the answers of round %d", round)
			.anySatisfy(answer -> assertThat(answer.getResponse().getStatus())
				.isEqualTo(HttpStatus.CONFLICT.value()));
	}

	/** Core keeps a change with the answer 200, and keeps no part of a change with another answer. */
	private static void assertKept(MvcTestResult answer, boolean changeIsStored, String change, int round) {
		assertThat(changeIsStored).as("%s is stored after the answer %d of round %d", change,
				answer.getResponse().getStatus(), round)
			.isEqualTo(answer.getResponse().getStatus() == HttpStatus.OK.value());
	}

	/**
	 * Sends the changes on their own threads, which wait at a barrier until each of them is ready, so that the changes
	 * start together.
	 *
	 * @return the answers in the order of the changes
	 */
	@SafeVarargs
	private static List<MvcTestResult> atTheSameTime(Callable<MvcTestResult>... changes) throws Exception {
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			var together = new CyclicBarrier(changes.length);
			List<Future<MvcTestResult>> pending = new ArrayList<>();
			for (Callable<MvcTestResult> change : changes) {
				pending.add(threads.submit(() -> {
					together.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
					return change.call();
				}));
			}
			List<MvcTestResult> answers = new ArrayList<>();
			for (Future<MvcTestResult> answer : pending) {
				answers.add(answer.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS));
			}
			return answers;
		}
	}

	/** Gives the 2 OpenCelium users the role {@code ADMIN} only and unlocks them in their user documents. */
	private void makeUnlockedAdmins(LoggedInUser first, LoggedInUser second) {
		mongo.updateMulti(new Query(where("_id").in(first.userId(), second.userId())),
				new Update().set(STORED_ROLES, List.of(Roles.ADMIN)).set(STORED_LOCKED, false), UserDocument.class);
	}

	/** The OpenCelium users with the role {@code ADMIN} that are not locked, in each tenant of the database. */
	private long unlockedAdmins() {
		return mongo.count(new Query(where(STORED_ROLES).is(Roles.ADMIN).and(STORED_LOCKED).is(false)),
				UserDocument.class);
	}

	/** A change of the OpenCelium user with the body, with the session JWT of the sender. */
	private MvcTestResult change(LoggedInUser sender, LoggedInUser user, String body) {
		return UserRequests.change(mvc, sender.sessionJwt(), user.userId(), body);
	}

	/**
	 * The JSON object with the fields in their order: a name and its value, then the next name and its value. A list is
	 * a JSON array.
	 */
	private static String fields(Object... namesAndValues) {
		Map<String, Object> fields = new LinkedHashMap<>();
		for (int i = 0; i < namesAndValues.length; i += 2) {
			fields.put((String) namesAndValues[i], namesAndValues[i + 1]);
		}
		return UserRequests.jsonBody(fields);
	}

	/** The stored user document of the OpenCelium user. */
	private UserDocument storedUser(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user %s", user.userId()).isNotNull();
		return stored;
	}

	/**
	 * Stores an OpenCelium user of the self-host tenant that is not locked, with the roles, an email and a password that
	 * no other case uses, and logs it in with the local login.
	 */
	private LoggedInUser logInANewUser(String prefix, String... roles) {
		String username = newUsername(prefix);
		String password = newPassword();
		UserDocument user = UserFixture.aUser(username, password)
			.withEmail(newEmail())
			.withRoles(roles)
			.storeIn(tenantRunner, documents);
		MvcTestResult login = LoginRequests.logIn(mvc, username, password);
		assertThat(login).as("the login of the user %s", user.id()).hasStatusOk();
		return new LoggedInUser(user.id(), LoginRequests.sessionJwtOf(login));
	}

	/** Stores an OpenCelium user of the self-host tenant that is not locked, with the roles. */
	private void storeUser(String prefix, String... roles) {
		UserFixture.aUser(newUsername(prefix), newPassword()).withRoles(roles).storeIn(tenantRunner, documents);
	}

	/** Stores a locked OpenCelium user of the self-host tenant with the roles. */
	private void storeLockedUser(String prefix, String... roles) {
		UserFixture.aUser(newUsername(prefix), newPassword())
			.withRoles(roles)
			.locked()
			.storeIn(tenantRunner, documents);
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
