package io.opencelium.core.workers.list;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.bson.Document;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.BrokerOfCore;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.TestWorker;
import io.opencelium.core.testsupport.WorkerRequests;
import io.opencelium.execution.testsupport.LocalRabbitMq;
import io.opencelium.execution.testsupport.LocalRabbitMq.BrokerUser;
import io.opencelium.execution.transport.amqp.AmqpConnection;

import static io.opencelium.core.testsupport.BrokerOfCore.LONGEST_WAIT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// A false sender can make new keys for each heartbeat, so the number of the new workers and their time in the list have a
/// limit.
@MongoIntegrationTest
@AutoConfigureMockMvc
class NewWorkerLimitTest {

	/// Later than the clock of the computer, by which the database deletes a worker. So only core can leave it out here.
	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final Duration TIME_IN_THE_LIST = Duration.ofHours(24);

	private static final Duration A_SECOND = Duration.ofSeconds(1);

	private static final String COLLECTION = "workers";

	private static LocalRabbitMq broker;

	private static BrokerUser user;

	private static AmqpConnection connectionOfTheWorkers;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, NewWorkerLimitTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@TempDir
	Path tmp;

	private String admin;

	@BeforeAll
	static void makeTheVirtualHost() {
		broker = new LocalRabbitMq(NewWorkerLimitTest.class);
		user = broker.newUser();
		connectionOfTheWorkers = TestWorker.connectionTo(broker, user);
	}

	@AfterAll
	static void deleteTheVirtualHost() {
		connectionOfTheWorkers.close();
		broker.close();
	}

	@BeforeEach
	void startWithAnEmptyList() {
		moveTheClockTo(NOW);
		mongo.getCollection(COLLECTION).deleteMany(new Document());
		BrokerOfCore.connectWithAQueue(mvc, admin, broker, user);
	}

	/// RabbitMQ gives the messages to core in their order, so the heartbeat of the first worker comes after the one that core
	/// ignores.
	@Test
	void listIgnoresOnlyTheOtherNewWorkersWhenItHas100() {
		List<TestWorker> workers = aListWith100Workers();
		CLOCK.advance(Duration.ofMinutes(1));

		send(aWorker("worker-101"), 1);
		send(workers.getFirst(), 2);

		awaitTheLastHeartbeatAt(CLOCK.instant(), workers.getFirst());
		assertThat(ids()).as("the workers in the list")
			.containsExactlyInAnyOrderElementsOf(workers.stream().map(TestWorker::id).toList());
	}

	@Test
	void listTakesAnotherNewWorkerAfterTheTimeOfThe100Workers() {
		aListWith100Workers();

		moveTheClockTo(NOW.plus(TIME_IN_THE_LIST).plus(A_SECOND));
		TestWorker next = aWorker("worker-101");
		send(next, 1);

		awaitTheLastHeartbeatAt(CLOCK.instant(), next);
		assertThat(ids()).as("the workers in the list").containsExactly(next.id());
	}

	@Test
	void listHasANewWorkerUntil24HoursAfterItsLastHeartbeat() {
		TestWorker worker = aWorker("worker-1");
		send(worker, 1);
		awaitTheLastHeartbeatAt(NOW, worker);
		Instant last = NOW.plus(Duration.ofHours(23));
		moveTheClockTo(last);
		send(worker, 2);
		awaitTheLastHeartbeatAt(last, worker);

		moveTheClockTo(last.plus(TIME_IN_THE_LIST).minus(A_SECOND));
		assertThat(ids()).as("1 second before the end").containsExactly(worker.id());

		moveTheClockTo(last.plus(TIME_IN_THE_LIST).plus(A_SECOND));
		assertThat(ids()).as("1 second after the end").isEmpty();
	}

	@Test
	void theDatabaseDeletesANewWorker24HoursAfterItsLastHeartbeat() {
		TestWorker worker = aWorker("worker-1");
		send(worker, 1);
		awaitTheLastHeartbeatAt(NOW, worker);

		Document index = theOnlyIndexWithAnEndTime();
		String endTime = index.get("key", Document.class).keySet().iterator().next();
		Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", worker.id())).first();
		assertThat(stored).as("the document with the worker ID").isNotNull();
		Instant deleted = stored.getDate(endTime)
			.toInstant()
			.plusSeconds(index.get("expireAfterSeconds", Number.class).longValue());

		assertThat(Duration.between(NOW, deleted)).as("the time after the last heartbeat").isEqualTo(TIME_IN_THE_LIST);
	}

	@Test
	void listTakesAnotherNewWorkerWhenAnAdminAddsOneOfThe100() {
		TestWorker added = aListWith100Workers().getFirst();
		assertThat(WorkerRequests.add(mvc, admin, added.id())).as("the add").hasStatus2xxSuccessful();
		CLOCK.advance(Duration.ofMinutes(1));

		TestWorker next = aWorker("worker-101");
		send(next, 1);
		awaitTheLastHeartbeatAt(CLOCK.instant(), next);

		CLOCK.advance(Duration.ofMinutes(1));
		send(added, 2);
		awaitTheLastHeartbeatAt(CLOCK.instant(), added);
		assertThat(ids()).as("the workers in the list").hasSize(101);
	}

	/// The heartbeat after the add must not bring the end time of a new worker back.
	@Test
	void listAndDatabaseKeepAnAddedWorkerWhenItSendsNoHeartbeatForMoreThan24Hours() {
		TestWorker worker = aWorker("worker-1");
		send(worker, 1);
		awaitTheLastHeartbeatAt(NOW, worker);
		assertThat(WorkerRequests.add(mvc, admin, worker.id())).as("the add").hasStatus2xxSuccessful();
		CLOCK.advance(A_SECOND);
		send(worker, 2);
		awaitTheLastHeartbeatAt(NOW.plus(A_SECOND), worker);

		moveTheClockTo(NOW.plus(TIME_IN_THE_LIST).plus(Duration.ofHours(1)));

		assertThat(WorkerRequests.stateOf(mvc, admin, worker.id())).as("the state 25 hours later")
			.isEqualTo(WorkerRequests.NOT_REACHABLE);
		String endTime = theOnlyIndexWithAnEndTime().get("key", Document.class).keySet().iterator().next();
		Document stored = mongo.getCollection(COLLECTION).find(new Document("_id", worker.id())).first();
		assertThat(stored).as("the document with the worker ID").isNotNull();
		assertThat(stored.get(endTime)).as("the time at which the database deletes the worker").isNull();
	}

	/// The database deletes the document only some time later, so it still has the name of the worker.
	@Test
	void addAndRemoveIgnoreANewWorkerThatLeftTheListAfter24Hours() {
		TestWorker gone = aWorker("worker-1");
		send(gone, 1);
		awaitTheLastHeartbeatAt(NOW, gone);
		moveTheClockTo(NOW.plus(TIME_IN_THE_LIST).plus(A_SECOND));
		TestWorker withTheSameName = TestWorker.in(tmp.resolve("other"), "worker-1", "1.2.0");
		send(withTheSameName, 1);
		awaitTheLastHeartbeatAt(CLOCK.instant(), withTheSameName);

		LoginRequests.assertProblem(WorkerRequests.add(mvc, admin, gone.id()), HttpStatus.NOT_FOUND, "worker-not-found");
		LoginRequests.assertProblem(WorkerRequests.remove(mvc, admin, gone.id()), HttpStatus.NOT_FOUND, "worker-not-found");
		assertThat(WorkerRequests.add(mvc, admin, withTheSameName.id())).as("the add of the worker with the same name")
			.hasStatus2xxSuccessful();
	}

	private List<TestWorker> aListWith100Workers() {
		List<TestWorker> workers = IntStream.rangeClosed(1, 100).mapToObj(number -> aWorker("worker-" + number)).toList();
		workers.forEach(worker -> send(worker, 1));
		await("the 100 workers in the list").atMost(LONGEST_WAIT).until(() -> ids().size() == 100);
		return workers;
	}

	private TestWorker aWorker(String name) {
		return TestWorker.in(tmp.resolve(name), name, "1.2.0");
	}

	private static void send(TestWorker worker, long number) {
		connectionOfTheWorkers.sendHeartbeat(worker.heartbeat(number));
	}

	/// With a new session JWT, because the old one has its own end time.
	private void moveTheClockTo(Instant time) {
		CLOCK.set(time);
		admin = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
	}

	private void awaitTheLastHeartbeatAt(Instant time, TestWorker worker) {
		await("the heartbeat in the list").atMost(LONGEST_WAIT)
			.until(() -> workers().stream()
				.anyMatch(entry -> worker.id().equals(entry.get(WorkerRequests.ID))
						&& time.toString().equals(entry.get(WorkerRequests.LAST_HEARTBEAT_AT))));
	}

	private List<Object> ids() {
		return workers().stream().map(entry -> entry.get(WorkerRequests.ID)).toList();
	}

	private List<Map<String, Object>> workers() {
		return WorkerRequests.workersOf(WorkerRequests.list(mvc, admin));
	}

	private Document theOnlyIndexWithAnEndTime() {
		List<Document> indexes = mongo.getCollection(COLLECTION)
			.listIndexes()
			.into(new ArrayList<>())
			.stream()
			.filter(index -> index.containsKey("expireAfterSeconds"))
			.toList();
		assertThat(indexes).as("the indexes that delete a worker").hasSize(1);
		return indexes.getFirst();
	}

}
