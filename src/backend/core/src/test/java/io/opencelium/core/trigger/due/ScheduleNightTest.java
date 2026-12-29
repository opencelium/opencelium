package io.opencelium.core.trigger.due;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.bson.Document;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;

import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;

import static org.assertj.core.api.Assertions.assertThat;

@MongoIntegrationTest
@AutoConfigureMockMvc
class ScheduleNightTest {

	private static final MutableClock CLOCK = new MutableClock(Instant.parse("2030-01-02T02:00:00Z"));

	private static final String AT_HALF_PAST_2 = "0 30 2 * * *";

	private static final String EACH_30_MINUTES = "0 */30 * * * *";

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, ScheduleNightTest.class, () -> dataDir);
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

	private AdminSchedules admin;

	@BeforeEach
	void removeTheSchedulesOfTheLastTest() {
		mongo.getCollection("schedules").deleteMany(new Document());
		admin = new AdminSchedules(mvc, mongo);
	}

	/// The clock of Berlin goes from 02:00 to 03:00 at 01:00Z.
	@Test
	void theDailyScheduleStarts1RunAt3AndTheOtherOneContinuesEach30MinutesWhenTheClockJumpsOverHalfPast2() {
		assertStartOnlyAtTheirTimes("2030-03-30T23:45:00Z",
				List.of("2030-03-31T00:00:00Z", "2030-03-31T00:30:00Z", "2030-03-31T01:00:00Z", "2030-03-31T01:30:00Z"),
				"2030-03-31T01:00:00Z", "2030-04-01T00:30:00Z");
	}

	/// The clock of Berlin goes from 03:00 back to 02:00 at 01:00Z, so it shows 02:30 at 00:30Z and at 01:30Z.
	@Test
	void theDailyScheduleStarts1RunAtTheFirstHalfPast2AndTheOtherOneContinuesEach30MinutesWhenTheClockShowsIt2Times() {
		assertStartOnlyAtTheirTimes("2030-10-26T23:45:00Z",
				List.of("2030-10-27T00:00:00Z", "2030-10-27T00:30:00Z", "2030-10-27T01:00:00Z", "2030-10-27T01:30:00Z",
						"2030-10-27T02:00:00Z"),
				"2030-10-27T00:30:00Z", "2030-10-28T01:30:00Z");
	}

	/// The schedule for each 30 minutes shows at each time that core looked for the due schedules.
	private void assertStartOnlyAtTheirTimes(String beforeTheNight, List<String> each30Minutes, String daily,
			String nextDaily) {
		CLOCK.set(Instant.parse(beforeTheNight));
		String workflowOfTheDaily = admin.aWorkflowIn("Europe/Berlin");
		String workflowOfEach30Minutes = admin.aWorkflowIn("Europe/Berlin");
		String dailySchedule = admin.aScheduleOf(workflowOfTheDaily, "Each night", AT_HALF_PAST_2);
		admin.aScheduleOf(workflowOfEach30Minutes, "Each 30 minutes", EACH_30_MINUTES);

		for (String time : each30Minutes) {
			CLOCK.set(Instant.parse(time));
			admin.awaitTheRunAt(workflowOfEach30Minutes, time);
			if (time.equals(daily)) {
				admin.awaitTheRunAt(workflowOfTheDaily, daily);
			}
		}

		admin.assertStayTheOnlyDueTimesOf(workflowOfTheDaily, daily);
		assertThat(admin.dueTimesOf(workflowOfEach30Minutes)).as("the times of the other schedule")
			.containsExactlyElementsOf(each30Minutes);
		assertThat(admin.read(dailySchedule)).containsEntry("nextRunAt", nextDaily);
	}

}
