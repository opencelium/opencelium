package io.opencelium.core.trigger.due;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import com.mongodb.MongoWriteException;
import org.assertj.core.groups.Tuple;
import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.trigger.schedule.DueScheduleService;

import static io.opencelium.core.trigger.due.AdminSchedules.LONGEST_WAIT;
import static io.opencelium.core.trigger.due.AdminSchedules.TIME_OF_2_LOOKS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;

/// The first instance is the application of the test class. A test starts the second one on the same database, the same
/// data directory and the same clock.
@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleInstancesTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String FIRST_TIME = "2030-01-02T02:01:00Z";

	private static final String SECOND_TIME = "2030-01-02T02:02:00Z";

	private static final String THIRD_TIME = "2030-01-02T02:03:00Z";

	private static final int NUMBER_OF_SCHEDULES = 10;

	/// The error number of MongoDB for a value that a unique index refuses.
	private static final int DUPLICATE_KEY = 11000;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleInstancesTest.class, () -> dataDir);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@MockitoSpyBean
	DueScheduleService dueSchedulesOfTheFirst;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	private final CountDownLatch endOfTheHold = new CountDownLatch(1);

	private @Nullable ConfigurableApplicationContext secondInstance;

	private AdminSchedules admin;

	@BeforeEach
	void removeTheSchedulesOfTheLastTestAndSetTheClock() {
		mongo.getCollection("schedules").deleteMany(new Document());
		CLOCK.set(NOW);
		admin = new AdminSchedules(mvc, mongo);
	}

	@AfterEach
	void endTheHoldAndTheSecondInstance() {
		endOfTheHold.countDown();
		if (secondInstance != null) {
			secondInstance.close();
		}
	}

	/// The run of the first time ends before the second instance starts, so only its record can refuse a second run.
	@Test
	void theSecondInstanceStartsNoSecondRunAndKeepsItsNextTimeWhenTheFirstOneStopsBetweenTheStartAndTheWrite() {
		String workflow = admin.aWorkflowIn("Europe/Berlin");
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		AtomicBoolean written = holdTheFirstWriteOfTheFirstInstance();
		CLOCK.set(Instant.parse(FIRST_TIME));
		assertThat(admin.awaitTheRunAt(workflow, FIRST_TIME)).containsEntry("state", "completed");
		assertThat(admin.read(schedule)).as("the schedule during the hold").containsEntry("nextRunAt", FIRST_TIME);

		startTheSecondInstance();
		admin.awaitTheNextTime(schedule, SECOND_TIME);
		assertThat(admin.dueTimesOf(workflow)).as("the times with a run").containsExactly(FIRST_TIME);
		CLOCK.set(Instant.parse(SECOND_TIME));
		admin.awaitTheRunAt(workflow, SECOND_TIME);
		admin.awaitTheNextTime(schedule, THIRD_TIME);
		assertThat(written).as("the write of the first instance ended").isFalse();
		endOfTheHold.countDown();
		await().atMost(LONGEST_WAIT).untilTrue(written);

		await().during(TIME_OF_2_LOOKS)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(admin.read(schedule)).containsEntry("nextRunAt", THIRD_TIME));
		assertThat(admin.dueTimesOf(workflow)).as("the times with a run").containsExactly(FIRST_TIME, SECOND_TIME);
	}

	@Test
	void theNextLookStartsNoSecondRunWhenTheDatabaseFailsBetweenTheStartAndTheWriteOfTheNextTime() {
		String workflow = admin.aWorkflowIn("Europe/Berlin");
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		willThrow(new DataAccessResourceFailureException("No answer.")).willCallRealMethod()
			.given(dueSchedulesOfTheFirst)
			.keepNextTime(any(), any());

		CLOCK.set(Instant.parse(FIRST_TIME));
		admin.awaitTheNextTime(schedule, SECOND_TIME);

		admin.assertStayTheOnlyDueTimesOf(workflow, FIRST_TIME);
	}

	@Test
	void bothInstancesTogetherStart1RunForEachScheduleAtEachTimeWhenManySchedulesHaveTheSameTimes() {
		String workflow = admin.aWorkflowIn("Europe/Berlin");
		List<String> schedules = IntStream.range(0, NUMBER_OF_SCHEDULES)
			.mapToObj(number -> admin.aScheduleOf(workflow, "Schedule " + number, EACH_MINUTE))
			.toList();
		startTheSecondInstance();

		List<String> times = List.of(FIRST_TIME, SECOND_TIME, THIRD_TIME);
		for (int number = 1; number <= times.size(); number++) {
			CLOCK.set(Instant.parse(times.get(number - 1)));
			int runs = number * NUMBER_OF_SCHEDULES;
			await().atMost(LONGEST_WAIT)
				.untilAsserted(() -> assertThat(admin.dueTimesOf(workflow)).as("the times with a run").hasSize(runs));
		}

		await().during(TIME_OF_2_LOOKS)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(admin.runsOf(workflow)).extracting("startedBy.schedule", "startedBy.dueAt")
				.containsExactlyInAnyOrderElementsOf(schedules.stream()
					.flatMap(schedule -> times.stream().<Tuple>map(time -> tuple(schedule, time)))
					.toList()));
	}

	/// A search before the start cannot refuse a second run when 2 core instances search at the same moment.
	@Test
	void theDatabaseRefusesASecondRunOfAScheduleForTheSameTimeAndNoRunWithoutASchedule() {
		String workflow = admin.aWorkflowIn("Europe/Berlin");
		admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		CLOCK.set(Instant.parse(FIRST_TIME));
		String run = (String) admin.awaitTheRunAt(workflow, FIRST_TIME).get("run");

		assertThatThrownBy(() -> StoredRuns.keepACopy(mongo, run)).as("the second run for the same time")
			.isExactlyInstanceOf(MongoWriteException.class)
			.isInstanceOfSatisfying(MongoWriteException.class, refusal -> assertThat(refusal.getCode())
				.as("the error number").isEqualTo(DUPLICATE_KEY));

		String runOfAUser = (String) RunRequests
			.startAndAwaitTheEnd(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), admin.aWorkflowIn("Europe/Berlin"))
			.get("run");
		assertThatNoException().as("the second run of an OpenCelium user")
			.isThrownBy(() -> StoredRuns.keepACopy(mongo, runOfAUser));
	}

	private void startTheSecondInstance() {
		secondInstance = CoreStartup.runAsAnInstance(CLOCK, dataDir, LocalMongo.uriFor(ScheduleInstancesTest.class));
	}

	private AtomicBoolean holdTheFirstWriteOfTheFirstInstance() {
		AtomicBoolean first = new AtomicBoolean(true);
		AtomicBoolean written = new AtomicBoolean();
		willAnswer(call -> {
			if (!first.getAndSet(false)) {
				return call.callRealMethod();
			}
			// It ends without the test too, so that a failed test does not hold the end of the application.
			endOfTheHold.await(60, TimeUnit.SECONDS);
			Object result = call.callRealMethod();
			written.set(true);
			return result;
		}).given(dueSchedulesOfTheFirst).keepNextTime(any(), any());
		return written;
	}

}
