package io.opencelium.core.trigger.webhook;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WebhookRequests;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static io.opencelium.core.testsupport.ScheduleRequests.lastRun;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.awaitility.Awaitility.await;

/// The default admin owns each workflow and logs in again for each request, so the clock can move between 2 requests.
/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@ExtendWith(OutputCaptureExtension.class)
class WebhookLastRunIntegrationTest {

	private static final String FIRST_TIME = "2030-01-02T02:00:00Z";

	private static final String SECOND_TIME = "2030-01-02T02:01:00Z";

	private static final String THIRD_TIME = "2030-01-02T02:03:00Z";

	private static final String FOURTH_TIME = "2030-01-02T02:04:00Z";

	/// The latest start time of a run that the first time gives.
	private static final String ONE_HOUR_LATER = "2030-01-02T03:00:00Z";

	/// The database deletes a session at its end on the clock of the server, so the clock of a test is in the future.
	private static final MutableClock CLOCK = new MutableClock(Instant.parse(FIRST_TIME));

	/// In real time. Core looks for a due schedule each second.
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, WebhookLastRunIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@TestBean
	Clock clock;

	static Clock clock() {
		return CLOCK;
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	RecordedJobMessages jobMessages;

	@BeforeEach
	void removeTheDataOfTheLastTestAndSetTheClock() {
		mongo.getCollection("webhooks").deleteMany(new Document());
		mongo.getCollection("schedules").deleteMany(new Document());
		CLOCK.set(Instant.parse(FIRST_TIME));
	}

	@AfterEach
	void letTheHeldTurnsGo() {
		StoredRuns.removeEachWithoutATurn(mongo);
		jobMessages.reset();
	}

	@Test
	void readAndListShowTheNewestRunWithItsStateWhenEachCallStartsARun() throws Exception {
		Webhook webhook = aWebhookOf(aWorkflow());
		assertShows(webhook, null);

		String first = aCompletedRunOf(webhook);
		assertShows(webhook, lastRun(first, FIRST_TIME, "completed"));

		CLOCK.set(Instant.parse(SECOND_TIME));
		RunRequests.holdTheTurns(mvc, jobMessages);
		String second = WebhookCalls.runOf(calls().withTheHeader(webhook));
		assertShows(webhook, lastRun(second, SECOND_TIME, "waiting"));

		jobMessages.letGo();
		assertCompletes(second);
		assertShows(webhook, lastRun(second, SECOND_TIME, "completed"));
	}

	/// The runs of the schedule and of the OpenCelium user are the newest ones of the workflow.
	@Test
	void listGivesEachWebhookOnlyItsOwnRunWhenOtherTriggersAndAnOpenCeliumUserStartTheSameWorkflow() throws Exception {
		String workflow = aWorkflow();
		Webhook first = aWebhookOf(workflow);
		Webhook second = aWebhookOf(workflow);
		Webhook withoutARun = aWebhookOf(workflow);
		String schedule = ScheduleRequests.keyOf(ScheduleRequests.make(mvc, sessionJwt(),
				ScheduleRequests.makeBody(workflow, "Third minute", "0 3 * * * *", true)));
		String ofTheFirst = aCompletedRunOf(first);
		CLOCK.set(Instant.parse(SECOND_TIME));
		String ofTheSecond = aCompletedRunOf(second);
		CLOCK.set(Instant.parse(THIRD_TIME));
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(
					ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, sessionJwt(), schedule)).get("lastRun"))
				.as("the last run of the schedule")
				.isNotNull());
		CLOCK.set(Instant.parse(FOURTH_TIME));
		assertThat(RunRequests.startAndAwaitTheEnd(mvc, sessionJwt(), workflow)).as("the run of the OpenCelium user")
			.containsEntry("state", "completed");

		List<Map<String, @Nullable Object>> list = list();

		assertThat(list).as("the list")
			.extracting(entry -> entry.get("key"), entry -> entry.get("lastRun"))
			.containsExactlyInAnyOrder(tuple(first.key(), lastRun(ofTheFirst, FIRST_TIME, "completed")),
					tuple(second.key(), lastRun(ofTheSecond, SECOND_TIME, "completed")),
					tuple(withoutARun.key(), null));
		assertThat(list).allSatisfy(entry -> assertThat(entry).isEqualTo(read((String) entry.get("key"))));
	}

	/// Nothing writes such an end at that moment, so the run record can still show a run that waits.
	@Test
	void readAndListShowAFailedRunWhenOnlyTheTimeGivesItsEnd() throws Exception {
		Webhook webhook = aWebhookOf(aWorkflow());
		RunRequests.holdTheTurns(mvc, jobMessages);
		String run = WebhookCalls.runOf(calls().withTheHeader(webhook));
		assertShows(webhook, lastRun(run, FIRST_TIME, "waiting"));

		CLOCK.set(Instant.parse(ONE_HOUR_LATER));

		assertShows(webhook, lastRun(run, FIRST_TIME, "failed"));
	}

	@Test
	void changeAndANewAccessKeyGiveTheLastRunWhenTheWebhookHasARun() throws Exception {
		Webhook webhook = aWebhookOf(aWorkflow());
		Map<String, @Nullable Object> lastRun = lastRun(aCompletedRunOf(webhook), FIRST_TIME, "completed");

		MvcTestResult change = WebhookRequests.change(mvc, sessionJwt(), webhook.key(), "{\"name\": \"Shop\"}");
		MvcTestResult replacement = WebhookRequests.replaceTheAccessKey(mvc, sessionJwt(), webhook.key());

		assertThat(WebhookRequests.fieldsOf(change)).as("the response of the change")
			.containsEntry("name", "Shop")
			.containsEntry("lastRun", lastRun)
			.isEqualTo(read(webhook.key()));
		assertThat(WebhookRequests.withoutTheAccessKey(replacement)).as("the response with the new access key")
			.isEqualTo(read(webhook.key()));
	}

	static Stream<Named<BiConsumer<MongoTemplate, String>>> damages() {
		return Stream.of(Named.of("an unknown state", WebhookLastRunIntegrationTest::setAnUnknownState),
				Named.of("texts in place of the times", StoredRuns::damageTheTimes));
	}

	private static void setAnUnknownState(MongoTemplate mongo, String run) {
		assertThat(mongo.getCollection(StoredRuns.COLLECTION)
			.updateOne(new Document("_id", run), new Document("$set", new Document("state", "unknown")))
			.getModifiedCount()).as("the damaged run records").isEqualTo(1L);
	}

	@ParameterizedTest(name = "{0}")
	@MethodSource("damages")
	void readAndListLeaveOutADamagedRunAndTheLogNamesIt1Time(BiConsumer<MongoTemplate, String> damage,
			CapturedOutput output) throws Exception {
		Webhook webhook = aWebhookOf(aWorkflow());
		String readable = aCompletedRunOf(webhook);
		CLOCK.set(Instant.parse(SECOND_TIME));
		String damaged = aCompletedRunOf(webhook);
		damage.accept(mongo, damaged);

		assertShows(webhook, lastRun(readable, FIRST_TIME, "completed"));

		assertThat(output.getAll().lines().filter(line -> line.contains(damaged) && line.contains("damaged")))
			.as("the lines of the application log with the damaged run")
			.hasSize(1);
	}

	/// The self-host mode has only 1 tenant, so the test moves the stored run to another one.
	@Test
	void readAndListShowNoRunWhenTheRunBelongsToAnotherTenant() throws Exception {
		Webhook webhook = aWebhookOf(aWorkflow());
		String run = aCompletedRunOf(webhook);
		assertShows(webhook, lastRun(run, FIRST_TIME, "completed"));

		StoredRuns.moveToAnotherTenant(mongo, run);

		assertShows(webhook, null);
	}

	/// An aggregation can also examine the document of each webhook, so the limits are 10 above the 10 newest runs of each webhook.
	@Test
	void readAndListExamineOnlyTheNewestRunRecordsOfEachWebhookWhenEachOneHas150() throws Exception {
		String workflow = aWorkflow();
		Webhook first = aWebhookOf(workflow);
		Webhook second = aWebhookOf(workflow);
		String ofTheFirst = aCompletedRunOf(first);
		CLOCK.set(Instant.parse(SECOND_TIME));
		String ofTheSecond = aCompletedRunOf(second);
		Map<String, @Nullable Object> lastOfTheFirst = lastRun(StoredRuns.keepLaterRuns(mongo, ofTheFirst, 149),
				"2030-01-02T04:29:00Z", "completed");
		Map<String, @Nullable Object> lastOfTheSecond = lastRun(StoredRuns.keepLaterRuns(mongo, ofTheSecond, 149),
				"2030-01-02T04:30:00Z", "completed");
		List<String> webhooks = List.of(first.key(), second.key());

		long forTheRead = StoredRuns.examinedDuring(mongo,
				() -> assertThat(read(first.key())).as("the read").containsEntry("lastRun", lastOfTheFirst), webhooks);
		long forTheList = StoredRuns.examinedDuring(mongo, () -> assertThat(list()).as("the list")
			.extracting(entry -> entry.get("key"), entry -> entry.get("lastRun"))
			.containsExactlyInAnyOrder(tuple(first.key(), lastOfTheFirst), tuple(second.key(), lastOfTheSecond)),
				webhooks);

		assertThat(forTheRead).as("the run records that the database examines for the read").isLessThanOrEqualTo(20L);
		assertThat(forTheList).as("the run records that the database examines for the list").isLessThanOrEqualTo(40L);
	}

	private void assertShows(Webhook webhook, @Nullable Map<String, @Nullable Object> lastRun) {
		Map<String, @Nullable Object> read = read(webhook.key());
		assertThat(read).as("the read").containsEntry("lastRun", lastRun);
		assertThat(list()).as("the list").containsExactly(read);
	}

	private String aCompletedRunOf(Webhook webhook) throws Exception {
		String run = WebhookCalls.runOf(calls().withTheHeader(webhook));
		assertCompletes(run);
		return run;
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record").containsEntry("state", "completed");
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Map<String, @Nullable Object> read(String key) {
		return WebhookRequests.fieldsOf(WebhookRequests.read(mvc, sessionJwt(), key));
	}

	private List<Map<String, @Nullable Object>> list() {
		return WebhookRequests.entriesOf(WebhookRequests.list(mvc, sessionJwt()));
	}

	private Webhook aWebhookOf(String workflow) {
		return WebhookCalls.make(mvc, sessionJwt(), workflow, "link-and-key");
	}

	private String aWorkflow() {
		String workflow = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID()).toString();
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt(), workflow));
	}

	private String sessionJwt() {
		return LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
