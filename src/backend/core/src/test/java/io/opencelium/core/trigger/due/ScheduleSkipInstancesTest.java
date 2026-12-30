package io.opencelium.core.trigger.due;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.IntStream;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.stubbing.Answer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.CoreStartup;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.trigger.schedule.DueScheduleService;

import static io.opencelium.core.testsupport.ScheduleRequests.lastRun;
import static io.opencelium.core.testsupport.ScheduleRequests.noSkippedStart;
import static io.opencelium.core.testsupport.ScheduleRequests.skipped;
import static io.opencelium.core.trigger.due.AdminSchedules.LONGEST_WAIT;
import static io.opencelium.core.trigger.due.AdminSchedules.TIME_OF_2_LOOKS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.BDDMockito.willThrow;

/// The first instance is the application of the test class. A test starts the second one on the same database, the same
/// data directory and the same clock. The first one holds the open run of the workflow, which has the choice `skip`.
@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleSkipInstancesTest {

	private static final Instant NOW = Instant.parse("2030-01-02T02:00:00Z");

	private static final MutableClock CLOCK = new MutableClock(NOW);

	private static final String SKIP = "{ \"secondStart\": \"skip\" }";

	private static final String EACH_MINUTE = "0 * * * * *";

	private static final String FIRST_TIME = "2030-01-02T02:01:00Z";

	private static final String SECOND_TIME = "2030-01-02T02:02:00Z";

	private static final String THIRD_TIME = "2030-01-02T02:03:00Z";

	private static final String FOURTH_TIME = "2030-01-02T02:04:00Z";

	private static final String RUN_SKIPPED = "run-skipped";

	private static final int NUMBER_OF_SCHEDULES = 10;

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleSkipInstancesTest.class, () -> dataDir);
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

	@Autowired
	RecordedJobMessages jobMessagesOfTheFirst;

	private final CountDownLatch endOfTheHold = new CountDownLatch(1);

	private final AtomicBoolean held = new AtomicBoolean();

	private final AtomicBoolean written = new AtomicBoolean();

	private @Nullable ConfigurableApplicationContext secondInstance;

	private AdminSchedules admin;

	@BeforeEach
	void removeTheSchedulesOfTheLastTestAndSetTheClock() {
		mongo.getCollection("schedules").deleteMany(new Document());
		CLOCK.set(NOW);
		admin = new AdminSchedules(mvc, mongo);
	}

	@AfterEach
	void endTheHoldsAndTheSecondInstance() {
		endOfTheHold.countDown();
		jobMessagesOfTheFirst.reset();
		if (secondInstance != null) {
			secondInstance.close();
		}
	}

	@Test
	void theSkippedStartCounts1TimeWhenTheFirstInstanceStopsBetweenTheRefusalAndTheCountOfTheSecondOne() {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		holdTheRunOfTheFirstTime(workflow);
		admin.awaitTheNextTime(schedule, SECOND_TIME);
		willAnswer(holdTheFirstCall()).given(dueSchedulesOfTheFirst).countSkippedStart(any(), any(), any());
		CLOCK.set(Instant.parse(SECOND_TIME));
		await().atMost(LONGEST_WAIT).untilTrue(held);
		assertThat(admin.read(schedule)).as("the schedule during the hold").containsEntry("skipped", noSkippedStart());

		startTheSecondInstance();
		admin.awaitTheSkippedStarts(schedule, skipped(1, SECOND_TIME, RUN_SKIPPED));
		CLOCK.set(Instant.parse(THIRD_TIME));
		admin.awaitTheSkippedStarts(schedule, skipped(2, THIRD_TIME, RUN_SKIPPED));
		assertThat(written).as("the count of the first instance ended").isFalse();
		endOfTheHold.countDown();
		await().atMost(LONGEST_WAIT).untilTrue(written);

		admin.assertKeepsTheSkippedStarts(schedule, skipped(2, THIRD_TIME, RUN_SKIPPED));
		assertThat(admin.read(schedule)).containsEntry("nextRunAt", FOURTH_TIME);
		assertThat(admin.dueTimesOf(workflow)).as("the times with a run").containsExactly(FIRST_TIME);
	}

	@Test
	void bothInstancesTogetherCountEachTimeOfEachSchedule1TimeWhenManySchedulesHaveTheSameTimes() {
		String workflow = admin.aWorkflowWith(SKIP);
		String first = admin.aScheduleOf(workflow, "First", EACH_MINUTE);
		holdTheRunOfTheFirstTime(workflow);
		admin.awaitTheNextTime(first, SECOND_TIME);
		IntStream.range(1, NUMBER_OF_SCHEDULES)
			.forEach(number -> admin.aScheduleOf(workflow, "Schedule " + number, EACH_MINUTE));
		startTheSecondInstance();

		List<String> times = List.of(SECOND_TIME, THIRD_TIME, FOURTH_TIME);
		for (int number = 1; number <= times.size(); number++) {
			String time = times.get(number - 1);
			int count = number;
			CLOCK.set(Instant.parse(time));
			await().atMost(LONGEST_WAIT).untilAsserted(() -> assertEachScheduleShows(count, time));
		}

		await().during(TIME_OF_2_LOOKS)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertEachScheduleShows(3, FOURTH_TIME));
		assertThat(admin.dueTimesOf(workflow)).as("the times with a run").containsExactly(FIRST_TIME);
	}

	/// The second instance gets the refusal of `skip` because of this run, and the time has its run.
	@Test
	void theTimeWithARunCountsAsNoSkippedStartWhenTheRunOfTheOtherInstanceIsOpen() {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		willAnswer(holdTheFirstCall()).given(dueSchedulesOfTheFirst).keepNextTime(any(), any());
		Object open = holdTheRunOfTheFirstTime(workflow);
		await().atMost(LONGEST_WAIT).untilTrue(held);

		startTheSecondInstance();
		admin.awaitTheNextTime(schedule, SECOND_TIME);
		endOfTheHold.countDown();
		await().atMost(LONGEST_WAIT).untilTrue(written);

		admin.assertKeepsTheSkippedStarts(schedule, noSkippedStart());
		assertThat(admin.read(schedule)).containsEntry("lastRun", lastRun(open, FIRST_TIME, "waiting"));
		assertThat(admin.dueTimesOf(workflow)).as("the times with a run").containsExactly(FIRST_TIME);
	}

	@Test
	void theNextLookCountsTheSkippedStart1TimeWhenTheDatabaseFailsBetweenTheRefusalAndTheCount() {
		String workflow = admin.aWorkflowWith(SKIP);
		String schedule = admin.aScheduleOf(workflow, "Each minute", EACH_MINUTE);
		holdTheRunOfTheFirstTime(workflow);
		admin.awaitTheNextTime(schedule, SECOND_TIME);
		willThrow(new DataAccessResourceFailureException("No answer.")).willCallRealMethod()
			.given(dueSchedulesOfTheFirst)
			.countSkippedStart(any(), any(), any());

		CLOCK.set(Instant.parse(SECOND_TIME));
		admin.awaitTheSkippedStarts(schedule, skipped(1, SECOND_TIME, RUN_SKIPPED));

		admin.assertKeepsTheSkippedStarts(schedule, skipped(1, SECOND_TIME, RUN_SKIPPED));
		assertThat(admin.read(schedule)).containsEntry("nextRunAt", THIRD_TIME);
	}

	private void assertEachScheduleShows(int count, String lastAt) {
		assertThat(admin.list()).as("the list")
			.hasSize(NUMBER_OF_SCHEDULES)
			.allSatisfy(schedule -> assertThat(schedule).containsEntry("skipped", skipped(count, lastAt, RUN_SKIPPED)));
	}

	/// Must come before the start of the second instance, which would take the run and hold no job message. Gives the run
	/// ID of the run, which stays open until the end of the test.
	private Object holdTheRunOfTheFirstTime(String workflow) {
		jobMessagesOfTheFirst.hold();
		CLOCK.set(Instant.parse(FIRST_TIME));
		await().atMost(LONGEST_WAIT).until(() -> jobMessagesOfTheFirst.held() == 1);
		return admin.runsOf(workflow).getFirst().get("run");
	}

	private void startTheSecondInstance() {
		secondInstance = CoreStartup.runAsAnInstance(CLOCK, dataDir,
				LocalMongo.uriFor(ScheduleSkipInstancesTest.class));
	}

	private Answer<Object> holdTheFirstCall() {
		AtomicBoolean first = new AtomicBoolean(true);
		return call -> {
			if (!first.getAndSet(false)) {
				return call.callRealMethod();
			}
			held.set(true);
			// It ends without the test too, so that a failed test does not hold the end of the application.
			endOfTheHold.await(60, TimeUnit.SECONDS);
			Object result = call.callRealMethod();
			written.set(true);
			return result;
		};
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
