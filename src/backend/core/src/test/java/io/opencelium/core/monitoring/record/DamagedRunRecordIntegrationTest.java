package io.opencelium.core.monitoring.record;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import org.bson.Document;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.MutableClock;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.TenantTasks;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * Core cannot write the end of a run whose stored run record is damaged. Such a run can hold the runs of its own workflow,
 * and never the ones of another workflow.
 * <ul>
 * <li>The runs of the other workflows get their turns, whatever the damage is: a value that is not there, a value of a wrong
 * type or an unknown state.</li>
 * <li>With the choice {@code wait}, the next run of the same workflow waits. The application log names the damaged run 1
 * time, so an operator can find the reason.</li>
 * <li>With the choice {@code skip}, core skips each start of the same workflow, until an operator removes the damaged run
 * record.</li>
 * <li>A reserved workflow counts as one with an open run, also when the state of its run is unknown. The database refuses
 * the turn of each other run of this workflow, so a search that finds these runs would use the turns of the other workflows
 * for nothing.</li>
 * <li>A damaged run that waits for its turn gets none.</li>
 * <li>2 kinds of damage do not stop the end of a run: a time that is stored as a text, and a reservation of the workflow or
 * of a place of the tenant that is still there after the end.</li>
 * </ul>
 * A test takes the run record away from the process of the run, as a crash does, and then damages it. The clock of the
 * application stands at 02:00:00 and moves only when a test moves it.
 */
@MongoIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class DamagedRunRecordIntegrationTest {

	private static final String START = "2030-01-02T02:00:00Z";

	private static final MutableClock CLOCK = new MutableClock(Instant.parse(START));

	/** The latest start time of a run that starts here comes after {@link #AFTER_THE_LONGEST_DOWNTIME}. */
	private static final Instant HALF_AN_HOUR_BEFORE_THE_END_OF_THE_DOWNTIME = Instant.parse("2030-01-03T01:30:00Z");

	/** The longest downtime is 24 hours, and the last sign of life of each lost run is from {@link #START}. */
	private static final Instant AFTER_THE_LONGEST_DOWNTIME = Instant.parse("2030-01-03T02:00:01Z");

	/** In this time, core examines its run queue again, also without a start and without an end of a run. */
	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, DamagedRunRecordIntegrationTest.class, () -> dataDir);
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

	@Autowired
	RecordedJobMessages jobMessages;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	RunService runs;

	@BeforeEach
	void resetTheClockAndTheData() {
		CLOCK.set(Instant.parse(START));
		StoredRuns.removeEach(mongo);
		mongo.getCollection("settings").deleteMany(new Document());
		jobMessages.reset();
	}

	@AfterEach
	void letTheJobMessagesGo() {
		jobMessages.letGo();
	}

	/** The longest downtime of the run is over. 2 runs of another workflow show 2 looks of core into the run queue. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("damages")
	void aLostRunWithADamagedRecordHoldsOnlyTheRunsOfItsWorkflowAndTheLogNamesIt1Time(
			BiConsumer<MongoTemplate, String> damage, CapturedOutput output) {
		String workflow = make("wait");
		String lost = startAndLoseTheProcess(workflow);
		damage.accept(mongo, lost);
		CLOCK.set(HALF_AN_HOUR_BEFORE_THE_END_OF_THE_DOWNTIME);
		String next = startALaterRun(workflow);
		String another = make("wait");

		CLOCK.set(AFTER_THE_LONGEST_DOWNTIME);

		assertCompletes(startALaterRun(another));
		assertCompletes(startALaterRun(another));
		assertThat(linesWith(lost, output)).as("the lines of the application log with the damaged run").isEqualTo(1L);
		assertThat(jobMessages.numberOf(next)).as("the job messages of the next run of the workflow").isZero();
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, next)).as("the next run of the workflow")
			.containsEntry("state", "waiting");
	}

	static Stream<Named<BiConsumer<MongoTemplate, String>>> damages() {
		return Stream.of(Named.of("no username of the sender", without("startedByUsername")),
				Named.of("no workflow name", without("workflowName")),
				Named.of("no time of the request", without("requestedAt")),
				Named.of("no workflow key", without("workflowKey")),
				Named.of("a node without a value", with("nodes", new Document("getTickets_1", null))),
				Named.of("an unknown state", with("state", "unknown")),
				Named.of("a number as the last sign of life", with("signOfLife", 5)),
				Named.of("texts in place of the times", StoredRuns::damageTheTimes));
	}

	/** The longest downtime of the run is over, so without the damage, the first start after it would give a run. */
	@ParameterizedTest(name = "{0}")
	@MethodSource("damages")
	void aLostRunWithADamagedRecordSkipsEachStartOfItsWorkflowUntilAnOperatorRemovesTheRecord(
			BiConsumer<MongoTemplate, String> damage) {
		String workflow = make("skip");
		String lost = startAndLoseTheProcess(workflow);
		damage.accept(mongo, lost);

		CLOCK.set(AFTER_THE_LONGEST_DOWNTIME);

		assertGivesRunSkipped(workflow);
		assertGivesRunSkipped(workflow);
		assertCompletes(start(make("skip")));
		StoredRuns.remove(mongo, lost);
		assertCompletes(start(workflow));
	}

	@Test
	void findWorkflowsWithAnOpenRunGivesAReservedWorkflowWhenTheStateOfItsRunIsUnknown() {
		String workflow = make("wait");
		with("state", "unknown").accept(mongo, startAndLoseTheProcess(workflow));

		assertThat(TenantTasks.call(tenantRunner, TenantId.SELF_HOST, runs::findWorkflowsWithAnOpenRun))
			.as("the workflows with an open run")
			.containsExactly(workflow);
	}

	/** Core needs the workflow key at the turn. The latest start time of the damaged run is 03:00:01. */
	@Test
	void aWaitingRunWithoutAWorkflowKeyGetsNoTurnAndHoldsNoOtherRunAndTheLogNamesItAtItsLatestStartTime(
			CapturedOutput output) {
		String workflow = make("wait");
		startAndLoseTheProcess(workflow);
		String waiting = startALaterRun(workflow);
		without("workflowKey").accept(mongo, waiting);
		String another = make("wait");

		assertCompletes(startALaterRun(another));
		CLOCK.set(Instant.parse("2030-01-02T03:00:01Z"));
		assertCompletes(startALaterRun(another));
		assertCompletes(startALaterRun(another));

		assertThat(linesWith(waiting, output)).as("the lines of the application log with the damaged run").isEqualTo(1L);
		assertThat(jobMessages.numberOf(waiting)).as("the job messages of the damaged run").isZero();
	}

	/** For example, a tool that imports JSON writes a time as a text. */
	@Test
	void aLostRunGetsItsEndAndTheNextRunStartsWhenTheLastSignOfLifeIsATextWithATime() {
		String workflow = make("wait");
		String lost = startAndLoseTheProcess(workflow);
		with("signOfLife", START).accept(mongo, lost);
		CLOCK.set(HALF_AN_HOUR_BEFORE_THE_END_OF_THE_DOWNTIME);
		String next = startALaterRun(workflow);
		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, next)).as("the next run before the end of the downtime")
			.containsEntry("state", "waiting");

		CLOCK.set(AFTER_THE_LONGEST_DOWNTIME);

		assertCompletes(next);
		assertThat(StoredRuns.find(mongo, lost)).as("the stored lost run")
			.containsEntry("state", "failed")
			.containsEntry("endedAt", Date.from(Instant.parse(START)));
	}

	@Test
	void theNextRunStartsWhenARunThatEndedStillHasItsReservation() {
		String workflow = make("wait");
		String ended = startAndLoseTheProcess(workflow);
		with("state", "completed").accept(mongo, ended);

		assertCompletes(startALaterRun(workflow));

		assertThat(StoredRuns.find(mongo, ended)).as("the stored first run")
			.containsEntry("state", "completed")
			.doesNotContainKey("reservedWorkflow");
	}

	/** Such a place would be lost for the tenant for all time, because no process ends this run again. */
	@Test
	void aRunThatEndedLosesItsPlaceOfTheTenantWhenThePlaceIsStillThere() {
		String workflow = make("parallel");
		String ended = startAndLoseTheProcess(workflow);
		with("state", "completed").accept(mongo, ended);
		with("reservedPlace", 3).accept(mongo, ended);

		assertCompletes(startALaterRun(workflow));

		assertThat(StoredRuns.find(mongo, ended)).as("the stored first run")
			.containsEntry("state", "completed")
			.doesNotContainKey("reservedPlace");
	}

	private static BiConsumer<MongoTemplate, String> without(String field) {
		return (mongo, run) -> change(mongo, run, new Document("$unset", new Document(field, "")));
	}

	private static BiConsumer<MongoTemplate, String> with(String field, Object value) {
		return (mongo, run) -> change(mongo, run, new Document("$set", new Document(field, value)));
	}

	private static void change(MongoTemplate mongo, String run, Document change) {
		long changed = mongo.getCollection(StoredRuns.COLLECTION)
			.updateOne(new Document("_id", run), change)
			.getModifiedCount();
		assertThat(changed).as("the damaged run records").isEqualTo(1L);
	}

	/** The run got its turn at 02:00:00, and its process ends before the engine starts it. */
	private String startAndLoseTheProcess(String workflow) {
		jobMessages.hold();
		String run = start(workflow);
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(jobMessages.held()).as("the held job messages").isEqualTo(1));
		String lost = StoredRuns.loseTheProcessOf(mongo, run);
		jobMessages.letGo();
		return lost;
	}

	private static long linesWith(String run, CapturedOutput output) {
		return output.getAll().lines().filter(line -> line.contains(run)).count();
	}

	/** Core skips the start of the workflow and keeps no run record of it. */
	private void assertGivesRunSkipped(String workflow) {
		long before = StoredRuns.count(mongo);

		MvcTestResult start = RunRequests.start(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);

		RunAssertions.assertSkipped(start);
		assertThat(StoredRuns.count(mongo)).as("the stored run records after the skipped start").isEqualTo(before);
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run").containsEntry("state", "completed");
	}

	/** The start is 1 second after the last one, so the earlier runs come first in the run queue. */
	private String startALaterRun(String workflow) {
		CLOCK.advance(Duration.ofSeconds(1));
		return start(workflow);
	}

	/** The default admin starts the workflow, also while the transport holds a job message. Gives the run ID. */
	private String start(String workflow) {
		return RunRequests.startDuringAHold(mvc, jobMessages, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow);
	}

	/** Makes a workflow that sends no request, with the choice for its second start, and gives its key. */
	private String make(String secondStart) {
		ObjectNode workflow = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID());
		workflow.putObject("settings").put("secondStart", secondStart);
		return WorkflowRequests.keyOf(
				WorkflowRequests.make(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), workflow.toString()));
	}

	/** Puts the record of the job messages between core and the transport of the application. */
	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
