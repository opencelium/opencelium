package io.opencelium.core.user.admin;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.bson.Document;
import org.bson.types.ObjectId;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.authz.Roles;
import io.opencelium.core.authz.StoredSender;
import io.opencelium.core.authz.StoredSenders;
import io.opencelium.core.setup.steps.SetupContext;
import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.IconRequests;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.fixture.ImageFiles;
import io.opencelium.core.testsupport.fixture.UserFixture;
import io.opencelium.core.user.OwnedResources;
import io.opencelium.core.user.store.UserDocument;

import static io.opencelium.core.testsupport.UserRequests.LOCKED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The delete mark: the first write of a delete puts a mark on the user document, and then the delete asks the
 * permission rule "tenant admin" with the stored sender a second time. A user document with the delete mark counts as
 * a deleted OpenCelium user for the stored sender, and as a locked OpenCelium user for the login and for the last admin
 * rule. A refused delete removes its own mark.
 * <p>
 * When 2 admins delete each other at the same time, at most 1 delete gets 204, the other gets the answer to a deleted
 * sender, 401 without a body, and core deletes only the OpenCelium user of a delete with 204. When 1 admin deletes the
 * other and the other locks the first at the same time, the delete gets 204 or 403 {@code access-denied}, and the lock
 * gets 200, 409 {@code last-admin}, or 401 without a body when its sender has the delete mark or is deleted already; the
 * delete and the lock never both succeed, and core keeps only a change with a successful answer. After each such round
 * the tenant keeps an unlocked admin, and each of the 2 admins that is stored and not locked passes the rule, so no
 * delete mark stays. Each round starts again with 2 new admins, and the new owner of each delete is the default admin.
 * <p>
 * A delete that stops before its end, because the move of the resources stops with an error, leaves the user document
 * with its delete mark. Then a local login of that OpenCelium user gets 403 {@code user-locked}, the requests of the
 * admin endpoints of that OpenCelium user get 401 without a body, and the last admin rule counts it as locked. A second
 * delete gets 204 and completes the delete: the tenant keeps no user document, no session record and no icon of the
 * OpenCelium user, and a local login with its username gets 401 {@code invalid-credentials}, as for an unknown username.
 * <p>
 * When the second ask of the rule refuses the sender, because the stored sender is locked at that read, the delete gets
 * 403 {@code access-denied} and removes its own delete mark: the collections of the delete hold the same documents as
 * before the request, the OpenCelium user logs in, and a later delete by another admin gets 204.
 * <p>
 * The move of the resources in this context is a fake of the contract that stops with an error 1 time for each
 * OpenCelium user that a case names, and does nothing for each other OpenCelium user. The stored senders of the access
 * control in this context are a wrapper of the stored senders of the application: it gives each read as the
 * application gives it, except the second read of the sender that a case names, which it gives as a locked sender. The
 * first read is that of the method security, and the second is the second ask of the delete. Each case starts with the
 * default admin as the only OpenCelium user, and locks it in its user document, so that only the admins of the case
 * count for the last admin rule. A locked OpenCelium user can be the new owner.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
class UserDeleteRaceIntegrationTest {

	private static final String DEFAULT_ADMIN = SetupContext.DEFAULT_ADMIN_USERNAME;

	/** The fields of the user document that a case reads or changes. */
	private static final String STORED_USERNAME = "username";

	private static final String STORED_LOCKED = "locked";

	/** The field of the delete mark: the user ID of the sender of a delete that has passed the second ask. */
	private static final String STORED_DELETE_MARK = "deleteMark";

	private static final String USERS = "users";

	private static final String SESSIONS = "sessions";

	/** The field of the session record with the user ID of the OpenCelium user of the session. */
	private static final String SESSION_USER_ID = "userId";

	private static final String ICONS = "icons";

	/** The collections that a delete changes before the move of the resources. */
	private static final List<String> COLLECTIONS_OF_THE_DELETE = List.of(USERS, SESSIONS, "tenant_secrets", ICONS);

	/** The start of the document ID of the icon of an OpenCelium user, before its user ID. */
	private static final String USER_ICON_ID_PREFIX = IconRequests.USERS + ":";

	private static final String ACCESS_DENIED = "access-denied";

	private static final String LAST_ADMIN = "last-admin";

	private static final String USER_LOCKED = "user-locked";

	private static final String INVALID_CREDENTIALS = "invalid-credentials";

	private static final String UNKNOWN_NEW_OWNER = "unknown-new-owner";

	/** How often a race case sends its 2 requests at the same time, each time with 2 new admins. */
	private static final int ROUNDS = 10;

	/** The longest wait of a request at the start barrier, and of the test for the answer of a request. */
	private static final Duration TIMEOUT = Duration.ofSeconds(30);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, UserDeleteRaceIntegrationTest.class, () -> dataDir);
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
	StoppableMove move;

	@Autowired
	LockAtTheSecondRead senders;

	@BeforeEach
	void keepOnlyTheDefaultAdminAndLockIt() {
		move.stopNoMove();
		senders.lockNoSender();
		mongo.remove(new Query(where(STORED_USERNAME).ne(DEFAULT_ADMIN)), UserDocument.class);
		mongo.updateFirst(new Query(where(STORED_USERNAME).is(DEFAULT_ADMIN)), new Update().set(STORED_LOCKED, true),
				UserDocument.class);
	}

	@Test
	void deleteLetsAtMostOneDeleteSucceedAndKeepsAnUnlockedAdminWhenTwoAdminsDeleteEachOtherAtTheSameTime()
			throws Exception {
		String newOwner = defaultAdminId();
		for (int round = 1; round <= ROUNDS; round++) {
			LoggedInUser first = logIn(storeAccount("ann", Roles.ADMIN));
			LoggedInUser second = logIn(storeAccount("bob", Roles.ADMIN));
			lockEachUserExcept(first, second);

			List<MvcTestResult> answers = atTheSameTime(
					() -> UserRequests.delete(mvc, first.sessionJwt(), second.userId(), newOwner),
					() -> UserRequests.delete(mvc, second.sessionJwt(), first.userId(), newOwner));

			for (MvcTestResult answer : answers) {
				if (!isAnswer(answer, HttpStatus.NO_CONTENT)) {
					assertDeletedSenderAnswer(answer, "the refused delete of round " + round);
				}
			}
			assertThat(answers).as("the answers 204 of round %d", round)
				.filteredOn(answer -> isAnswer(answer, HttpStatus.NO_CONTENT))
				.hasSizeLessThanOrEqualTo(1);
			assertThat(isStored(second)).as("the second admin is stored after the answer of the first delete of round %d",
					round)
				.isEqualTo(!isAnswer(answers.get(0), HttpStatus.NO_CONTENT));
			assertThat(isStored(first)).as("the first admin is stored after the answer of the second delete of round %d",
					round)
				.isEqualTo(!isAnswer(answers.get(1), HttpStatus.NO_CONTENT));
			assertAnUnlockedAdminPassesTheRule(round, first, second);
		}
	}

	@Test
	void deleteKeepsAnUnlockedAdminWhenOneAdminDeletesTheOtherAndTheOtherLocksItAtTheSameTime() throws Exception {
		String newOwner = defaultAdminId();
		for (int round = 1; round <= ROUNDS; round++) {
			LoggedInUser deleter = logIn(storeAccount("cal", Roles.ADMIN));
			LoggedInUser locker = logIn(storeAccount("dan", Roles.ADMIN));
			lockEachUserExcept(deleter, locker);

			List<MvcTestResult> answers = atTheSameTime(
					() -> UserRequests.delete(mvc, deleter.sessionJwt(), locker.userId(), newOwner),
					() -> UserRequests.change(mvc, locker.sessionJwt(), deleter.userId(),
							UserRequests.jsonBody(Map.of(LOCKED, true))));

			MvcTestResult delete = answers.get(0);
			MvcTestResult lock = answers.get(1);
			if (!isAnswer(delete, HttpStatus.NO_CONTENT)) {
				LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
			}
			if (!isAnswer(lock, HttpStatus.OK)) {
				if (lock.getResponse().getStatus() == HttpStatus.CONFLICT.value()) {
					LoginRequests.assertProblem(lock, HttpStatus.CONFLICT, LAST_ADMIN);
				}
				else {
					assertDeletedSenderAnswer(lock, "the refused lock of round " + round);
				}
			}
			assertThat(isAnswer(delete, HttpStatus.NO_CONTENT) && isAnswer(lock, HttpStatus.OK))
				.as("the delete and the lock of round %d both succeed", round)
				.isFalse();
			assertThat(isStored(locker)).as("the locked admin is stored after the answer %d of the delete of round %d",
					delete.getResponse().getStatus(), round)
				.isEqualTo(!isAnswer(delete, HttpStatus.NO_CONTENT));
			assertThat(storedUser(deleter).locked())
				.as("the deleter is locked after the answer %d of the lock of round %d", lock.getResponse().getStatus(),
						round)
				.isEqualTo(isAnswer(lock, HttpStatus.OK));
			assertAnUnlockedAdminPassesTheRule(round, deleter, locker);
		}
	}

	@Test
	void loginGivesStatus403UserLockedWhenADeleteOfTheUserStoppedBeforeItsEnd() {
		LoggedInUser admin = logIn(storeAccount("eli", Roles.ADMIN));
		Account user = storeAccount("fay", Roles.MEMBER);
		move.stopTheNextMoveOf(user.id());

		MvcTestResult stopped = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		assertStoppedWithAnError(stopped);
		assertThat(mongo.findById(user.id(), UserDocument.class)).as("the user document after the stopped delete")
			.isNotNull();
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, user.username(), user.password()), HttpStatus.FORBIDDEN,
				USER_LOCKED);
	}

	@Test
	void deleteGivesStatus204AndLeavesNoDataOfTheUserWhenASecondDeleteCompletesAStoppedDelete() {
		LoggedInUser admin = logIn(storeAccount("gus", Roles.ADMIN));
		Account user = storeAccount("hal", Roles.MEMBER);
		IconRequests.setMyIcon(mvc, logIn(user).sessionJwt(), ImageFiles.png(32, 32));
		move.stopTheNextMoveOf(user.id());
		assertStoppedWithAnError(UserRequests.delete(mvc, admin.sessionJwt(), user.id()));
		assertThat(mongo.findById(user.id(), UserDocument.class)).as("the user document after the stopped delete")
			.isNotNull();

		MvcTestResult second = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		assertThat(second).as("the second delete").hasStatus(HttpStatus.NO_CONTENT);
		assertThat(mongo.findById(user.id(), UserDocument.class)).as("the user document after the second delete")
			.isNull();
		assertThat(mongo.getCollection(SESSIONS).countDocuments(new Document(SESSION_USER_ID, user.id())))
			.as("the session records of the user after the second delete")
			.isZero();
		assertThat(mongo.getCollection(ICONS).countDocuments(new Document("_id", USER_ICON_ID_PREFIX + user.id())))
			.as("the stored icons of the user after the second delete")
			.isZero();
		LoginRequests.assertProblem(LoginRequests.logIn(mvc, user.username(), user.password()),
				HttpStatus.UNAUTHORIZED, INVALID_CREDENTIALS);
	}

	@Test
	void listGivesStatus401WithoutABodyWhenADeleteOfTheSenderStoppedBeforeItsEnd() {
		LoggedInUser admin = logIn(storeAccount("ida", Roles.ADMIN));
		LoggedInUser otherAdmin = logIn(storeAccount("jem", Roles.ADMIN));
		move.stopTheNextMoveOf(otherAdmin.userId());
		assertStoppedWithAnError(UserRequests.delete(mvc, admin.sessionJwt(), otherAdmin.userId()));

		MvcTestResult list = UserRequests.list(mvc, otherAdmin.sessionJwt());

		assertDeletedSenderAnswer(list, "the list of the admin with the delete mark");
	}

	@Test
	void changeGivesStatus409LastAdminWhenTheOnlyOtherUnlockedAdminHasTheDeleteMarkOfAStoppedDelete() {
		LoggedInUser admin = logIn(storeAccount("kai", Roles.ADMIN));
		LoggedInUser otherAdmin = logIn(storeAccount("lou", Roles.ADMIN));
		move.stopTheNextMoveOf(otherAdmin.userId());
		assertStoppedWithAnError(UserRequests.delete(mvc, admin.sessionJwt(), otherAdmin.userId()));

		MvcTestResult lock = UserRequests.change(mvc, admin.sessionJwt(), admin.userId(),
				UserRequests.jsonBody(Map.of(LOCKED, true)));

		LoginRequests.assertProblem(lock, HttpStatus.CONFLICT, LAST_ADMIN);
		assertThat(storedUser(admin).locked()).as("the stored lock state of the admin").isFalse();
	}

	@Test
	void changeGivesTheUserAsLockedWhenADeleteOfTheUserStoppedBeforeItsEnd() {
		LoggedInUser admin = logIn(storeAccount("mae", Roles.ADMIN));
		Account user = storeAccount("ned", Roles.MEMBER);
		move.stopTheNextMoveOf(user.id());
		assertStoppedWithAnError(UserRequests.delete(mvc, admin.sessionJwt(), user.id()));

		MvcTestResult change = UserRequests.change(mvc, admin.sessionJwt(), user.id(),
				UserRequests.jsonBody(Map.of(UserRequests.ROLES, List.of(Roles.ADMIN))));

		assertThat(change).as("the change of the user with the delete mark").hasStatusOk();
		assertThat(change).bodyJson().extractingPath("$." + LOCKED).as("the lock state in the answer").isEqualTo(true);
	}

	@Test
	void deleteReplacesTheDeleteMarkOfAnotherDeleteWhenItPassesTheSecondAskOfTheRule() {
		LoggedInUser firstAdmin = logIn(storeAccount("rae", Roles.ADMIN));
		LoggedInUser secondAdmin = logIn(storeAccount("sid", Roles.ADMIN));
		Account user = storeAccount("tam", Roles.MEMBER);
		String markOfTheFirstDelete = firstAdmin.userId();
		mongo.updateFirst(new Query(where("_id").is(user.id())),
				new Update().set(STORED_DELETE_MARK, markOfTheFirstDelete), UserDocument.class);
		move.stopTheNextMoveOf(user.id());

		assertStoppedWithAnError(UserRequests.delete(mvc, secondAdmin.sessionJwt(), user.id()));

		assertThat(mongo.findById(user.id(), UserDocument.class)).as("the user document after the stopped delete")
			.isNotNull()
			.extracting(UserDocument::deleteMark)
			.as("the delete mark after the second delete passed the second ask")
			.isEqualTo(secondAdmin.userId());
	}

	@Test
	void deleteGivesStatus400UnknownNewOwnerWhenTheNewOwnerHasTheDeleteMarkOfAStoppedDelete() {
		LoggedInUser admin = logIn(storeAccount("oli", Roles.ADMIN));
		Account stopped = storeAccount("pam", Roles.MEMBER);
		Account user = storeAccount("quy", Roles.MEMBER);
		move.stopTheNextMoveOf(stopped.id());
		assertStoppedWithAnError(UserRequests.delete(mvc, admin.sessionJwt(), stopped.id()));

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id(), stopped.id());

		LoginRequests.assertProblem(delete, HttpStatus.BAD_REQUEST, UNKNOWN_NEW_OWNER);
		assertThat(mongo.findById(user.id(), UserDocument.class)).as("the user document after the refused delete")
			.isNotNull()
			.extracting(UserDocument::deleteMark)
			.isNull();
	}

	@Test
	void deleteGivesStatus403AccessDeniedAndRemovesItsDeleteMarkWhenTheSecondAskOfTheRuleRefusesTheSender() {
		LoggedInUser admin = logIn(storeAccount("mia", Roles.ADMIN));
		Account user = storeAccount("ned", Roles.MEMBER);
		IconRequests.setMyIcon(mvc, logIn(user).sessionJwt(), ImageFiles.png(32, 32));
		List<List<Document>> before = collectionsOfTheDelete();
		Document senderBefore = storedDocument(admin);
		senders.lockAtTheSecondReadOf(admin.userId());

		MvcTestResult delete = UserRequests.delete(mvc, admin.sessionJwt(), user.id());

		LoginRequests.assertProblem(delete, HttpStatus.FORBIDDEN, ACCESS_DENIED);
		assertThat(senders.gaveTheLockedAnswer()).as("the locked answer of the second read of the sender").isTrue();
		assertThat(storedDocument(admin)).as("the user document of the sender after the refused delete")
			.isEqualTo(senderBefore);
		assertNothingChanged(before);
		assertThat(LoginRequests.logIn(mvc, user.username(), user.password()))
			.as("the login of the user after the refused delete")
			.hasStatusOk();
		LoggedInUser otherAdmin = logIn(storeAccount("oda", Roles.ADMIN));
		assertThat(UserRequests.delete(mvc, otherAdmin.sessionJwt(), user.id()))
			.as("a later delete of the user by another admin")
			.hasStatus(HttpStatus.NO_CONTENT);
	}

	/** Each collection of the delete holds the same documents as before the request. */
	private void assertNothingChanged(List<List<Document>> before) {
		List<List<Document>> after = collectionsOfTheDelete();
		for (int i = 0; i < COLLECTIONS_OF_THE_DELETE.size(); i++) {
			assertThat(after.get(i)).as("the documents of the collection %s", COLLECTIONS_OF_THE_DELETE.get(i))
				.containsExactlyInAnyOrderElementsOf(before.get(i));
		}
	}

	/** The documents of each collection of the delete, in the order of {@link #COLLECTIONS_OF_THE_DELETE}. */
	private List<List<Document>> collectionsOfTheDelete() {
		return COLLECTIONS_OF_THE_DELETE.stream()
			.map(collection -> mongo.getCollection(collection).find().into(new ArrayList<Document>()))
			.map(List::copyOf)
			.toList();
	}

	/** The request ended with the status code, and no error left the endpoint. */
	private static boolean isAnswer(MvcTestResult answer, HttpStatus status) {
		return answer.getUnresolvedException() == null && answer.getResponse().getStatus() == status.value();
	}

	/**
	 * The answer to a sender that the database does not hold any more, or whose user document has a delete mark: the
	 * status code 401 without a body.
	 */
	private static void assertDeletedSenderAnswer(MvcTestResult answer, String what) {
		assertThat(answer).as(what).hasStatus(HttpStatus.UNAUTHORIZED);
		assertThat(answer).as(what).bodyText().isEmpty();
	}

	/** The delete stopped with an error: an error left the endpoint, or the response has a status code of 500 or more. */
	private static void assertStoppedWithAnError(MvcTestResult delete) {
		if (delete.getUnresolvedException() != null) {
			return;
		}
		assertThat(delete.getResponse().getStatus()).as("the status code of the stopped delete")
			.isGreaterThanOrEqualTo(HttpStatus.INTERNAL_SERVER_ERROR.value());
	}

	/**
	 * At least 1 of the admins is stored and not locked, and each such admin passes the rule "tenant admin" with the
	 * stored sender, so that no delete mark stays on it.
	 */
	private void assertAnUnlockedAdminPassesTheRule(int round, LoggedInUser... admins) {
		List<LoggedInUser> unlocked = new ArrayList<>();
		for (LoggedInUser admin : admins) {
			UserDocument stored = mongo.findById(admin.userId(), UserDocument.class);
			if (stored != null && !stored.locked()) {
				unlocked.add(admin);
			}
		}
		assertThat(unlocked).as("the stored unlocked admins after round %d", round).isNotEmpty();
		for (LoggedInUser admin : unlocked) {
			assertThat(UserRequests.list(mvc, admin.sessionJwt()))
				.as("the list of the stored unlocked admin %s after round %d", admin.userId(), round)
				.hasStatusOk();
		}
	}

	/**
	 * Sends the requests on their own threads, which wait at a barrier until each of them is ready, so that the requests
	 * start together.
	 *
	 * @return the answers in the order of the requests
	 */
	@SafeVarargs
	private static List<MvcTestResult> atTheSameTime(Callable<MvcTestResult>... requests) throws Exception {
		try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
			var together = new CyclicBarrier(requests.length);
			List<Future<MvcTestResult>> pending = new ArrayList<>();
			for (Callable<MvcTestResult> request : requests) {
				pending.add(threads.submit(() -> {
					together.await(TIMEOUT.toSeconds(), TimeUnit.SECONDS);
					return request.call();
				}));
			}
			List<MvcTestResult> answers = new ArrayList<>();
			for (Future<MvcTestResult> answer : pending) {
				answers.add(answer.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS));
			}
			return answers;
		}
	}

	/**
	 * Locks each OpenCelium user except the 2 admins of the round, so that only they count for the last admin rule. The
	 * template changes the user IDs of the query into the stored form of the IDs, so the case examines that the 2 admins
	 * stay unlocked and that each other OpenCelium user is locked.
	 */
	private void lockEachUserExcept(LoggedInUser first, LoggedInUser second) {
		mongo.updateMulti(new Query(where("_id").nin(first.userId(), second.userId())),
				new Update().set(STORED_LOCKED, true), UserDocument.class);
		assertThat(storedUser(first).locked()).as("the lock state of the first admin of the round").isFalse();
		assertThat(storedUser(second).locked()).as("the lock state of the second admin of the round").isFalse();
		assertThat(mongo.count(new Query(where(STORED_LOCKED).is(false)), UserDocument.class))
			.as("the unlocked OpenCelium users of the round")
			.isEqualTo(2);
	}

	/** The user ID of the default admin of the setup. */
	private String defaultAdminId() {
		UserDocument defaultAdmin = mongo.findOne(new Query(where(STORED_USERNAME).is(DEFAULT_ADMIN)),
				UserDocument.class);
		assertThat(defaultAdmin).as("the default admin").isNotNull();
		return defaultAdmin.id();
	}

	private boolean isStored(LoggedInUser user) {
		return mongo.findById(user.userId(), UserDocument.class) != null;
	}

	/** The stored user document of the OpenCelium user. */
	private UserDocument storedUser(LoggedInUser user) {
		UserDocument stored = mongo.findById(user.userId(), UserDocument.class);
		assertThat(stored).as("the stored user %s", user.userId()).isNotNull();
		return stored;
	}

	/** The stored user document of the OpenCelium user with each of its fields, as the plain driver reads it. */
	private Document storedDocument(LoggedInUser user) {
		Document stored = mongo.getCollection(USERS).find(new Document("_id", new ObjectId(user.userId()))).first();
		assertThat(stored).as("the stored user document %s", user.userId()).isNotNull();
		return stored;
	}

	/** A successful local login of the OpenCelium user. */
	private LoggedInUser logIn(Account account) {
		MvcTestResult login = LoginRequests.logIn(mvc, account.username(), account.password());
		assertThat(login).as("the login of the user %s", account.id()).hasStatusOk();
		return new LoggedInUser(account.id(), LoginRequests.sessionJwtOf(login));
	}

	/**
	 * Stores a local OpenCelium user of the self-host tenant that is not locked, with the roles, and with a username and
	 * a password that no other case uses.
	 */
	private Account storeAccount(String prefix, String... roles) {
		String username = prefix + HexFormat.of().toHexDigits(ThreadLocalRandom.current().nextLong());
		String password = "Pw-" + UUID.randomUUID();
		UserDocument user = UserFixture.aUser(username, password).withRoles(roles).storeIn(tenantRunner, documents);
		return new Account(user.id(), username, password);
	}

	/** A stored local OpenCelium user. */
	private record Account(String id, String username, String password) {

		@Override
		public String toString() {
			return "Account[id=" + id + "]";
		}

	}

	/** The move of the resources in the context of this class: the fake of {@link StoppableMove}. */
	@TestConfiguration(proxyBeanMethods = false)
	static class StoppableMoveConfig {

		@Bean
		StoppableMove stoppableMove() {
			return new StoppableMove();
		}

	}

	/**
	 * A fake of the move of the resources of a deleted OpenCelium user. It moves nothing, and it stops with an error 1
	 * time for each OpenCelium user that a case names, so that the delete of that OpenCelium user stops before its end.
	 */
	static final class StoppableMove implements OwnedResources {

		private final Set<String> stops = ConcurrentHashMap.newKeySet();

		/** The next move of the resources of the OpenCelium user stops with an error. */
		void stopTheNextMoveOf(String userId) {
			stops.add(userId);
		}

		/** No move stops. */
		void stopNoMove() {
			stops.clear();
		}

		@Override
		public void move(String userId, String newOwnerId) {
			if (stops.remove(userId)) {
				throw new IllegalStateException("The move of the resources of the deleted OpenCelium user stopped.");
			}
		}

	}

	/**
	 * Puts the wrapper {@link LockAtTheSecondRead} around the stored senders of the application, so that the access
	 * control of this context reads each stored sender through it.
	 */
	@TestConfiguration(proxyBeanMethods = false)
	static class LockAtTheSecondReadConfig {

		@Bean
		static BeanPostProcessor lockAtTheSecondRead() {
			return new BeanPostProcessor() {

				@Override
				public Object postProcessAfterInitialization(Object bean, String beanName) {
					return bean instanceof StoredSenders stored && !(bean instanceof LockAtTheSecondRead)
							? new LockAtTheSecondRead(stored) : bean;
				}

			};
		}

	}

	/**
	 * A wrapper of the stored senders of the application. It gives each read as the application gives it, except the
	 * second read of the sender that a case names after the case named it: that read gives the stored sender as locked,
	 * as a lock by another admin between the 2 reads leaves it. Each later read is the read of the application again. It
	 * records that it gave that locked answer.
	 */
	static final class LockAtTheSecondRead implements StoredSenders {

		private final StoredSenders stored;

		private final Map<String, AtomicInteger> reads = new ConcurrentHashMap<>();

		private volatile boolean gaveTheLockedAnswer;

		LockAtTheSecondRead(StoredSenders stored) {
			this.stored = stored;
		}

		/** The second read of the sender from now on gives it as locked. */
		void lockAtTheSecondReadOf(String userId) {
			reads.put(userId, new AtomicInteger());
		}

		/** Each read is the read of the application, and no locked answer is recorded. */
		void lockNoSender() {
			reads.clear();
			gaveTheLockedAnswer = false;
		}

		/** Whether a read gave a stored sender as locked since the last {@link #lockNoSender()}. */
		boolean gaveTheLockedAnswer() {
			return gaveTheLockedAnswer;
		}

		@Override
		public Optional<StoredSender> find(String userId) {
			Optional<StoredSender> sender = stored.find(userId);
			AtomicInteger count = reads.get(userId);
			if (count != null && count.incrementAndGet() == 2) {
				reads.remove(userId);
				Optional<StoredSender> locked = sender.map(found -> new StoredSender(true, found.roles()));
				gaveTheLockedAnswer = gaveTheLockedAnswer || locked.isPresent();
				return locked;
			}
			return sender;
		}

	}

}
