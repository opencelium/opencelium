package io.opencelium.core.trigger.due;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bson.Document;
import org.jspecify.annotations.Nullable;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.ScheduleRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// The default admin logs in again for each call, so the clock of the application can move between 2 calls.
final class AdminSchedules {

	/// In real time. A look comes each second.
	static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	/// In real time. In it, core would do a start that it must not do.
	static final Duration TIME_OF_2_LOOKS = Duration.ofMillis(2_500);

	private final MockMvcTester mvc;

	private final MongoTemplate mongo;

	AdminSchedules(MockMvcTester mvc, MongoTemplate mongo) {
		this.mvc = mvc;
		this.mongo = mongo;
	}

	/// A run of the workflow is completed without a request.
	String aWorkflowIn(String timeZone) {
		return aWorkflowWith("{ \"timeZone\": \"" + timeZone + "\" }");
	}

	String aWorkflowWith(String settings) {
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt(), workflowBody(settings)));
	}

	String aWorkflowWithARequestTo(String url) {
		ObjectNode workflow = WorkflowFixture
			.withNode("getTickets_1", "{ \"type\": \"request\", \"method\": \"GET\", \"url\": \"" + url + "\" }")
			.put("name", "Sync " + UUID.randomUUID());
		workflow.putObject("settings").put("timeZone", "Europe/Berlin");
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt(), workflow.toString()));
	}

	static String workflowBody(String settings) {
		ObjectNode workflow = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID());
		workflow.set("settings", WorkflowFixture.withSettings(settings).get("settings"));
		return workflow.toString();
	}

	String aScheduleOf(String workflow, String name, String cron) {
		return ScheduleRequests.keyOf(ScheduleRequests.make(mvc, sessionJwt(),
				ScheduleRequests.makeBody(workflow, name, cron, true)));
	}

	Map<String, @Nullable Object> read(String schedule) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.read(mvc, sessionJwt(), schedule));
	}

	List<Map<String, @Nullable Object>> list() {
		return ScheduleRequests.entriesOf(ScheduleRequests.list(mvc, sessionJwt()));
	}

	Map<String, @Nullable Object> change(String schedule, String body) {
		return ScheduleRequests.fieldsOf(ScheduleRequests.change(mvc, sessionJwt(), schedule, body));
	}

	void switchTo(boolean enabled, String schedule) {
		assertThat(ScheduleRequests.switchList(mvc, sessionJwt(), ScheduleRequests.switchBody(enabled, schedule)))
			.as("the switch").hasStatus(HttpStatus.NO_CONTENT);
	}

	void awaitTheSkippedStarts(String schedule, Map<String, @Nullable Object> skipped) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(read(schedule)).as("the schedule").containsEntry("skipped", skipped));
	}

	void assertKeepsTheSkippedStarts(String schedule, Map<String, @Nullable Object> skipped) {
		await().during(TIME_OF_2_LOOKS)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(read(schedule)).as("the schedule").containsEntry("skipped", skipped));
	}

	void awaitTheNextTime(String schedule, String nextRunAt) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(read(schedule)).as("the schedule").containsEntry("nextRunAt", nextRunAt));
	}

	/// Without a change of the schedule, only a look of core moves the stored next time, so this also shows that a look
	/// came. During a pause, the response hides this time.
	static void awaitTheStoredNextTime(MongoTemplate mongo, String schedule, String nextRunAt) {
		await().atMost(LONGEST_WAIT).untilAsserted(() -> {
			Document stored = mongo.getCollection("schedules").find(new Document("_id", schedule)).first();
			assertThat(stored).as("the stored schedule")
				.isNotNull()
				.containsEntry("nextRunAt", Date.from(Instant.parse(nextRunAt)));
		});
	}

	/// The run record of each run of the workflow, also of a run that an OpenCelium user started.
	List<Map<String, Object>> runsOf(String workflow) {
		String sessionJwt = sessionJwt();
		return mongo.getCollection(StoredRuns.COLLECTION)
			.find(new Document("workflowKey", workflow))
			.map(stored -> stored.getString("_id"))
			.into(new ArrayList<>())
			.stream()
			.map(run -> {
				MvcTestResult read = RunRequests.read(mvc, sessionJwt, run);
				assertThat(read).as("the read of the run").hasStatusOk();
				return WorkflowRequests.fieldsOf(read);
			})
			.toList();
	}

	/// `dueAt` of each run of the workflow, in the order of the times. Each run must be one of a schedule.
	List<String> dueTimesOf(String workflow) {
		return runsOf(workflow).stream().map(AdminSchedules::dueTimeOf).sorted().toList();
	}

	private static String dueTimeOf(Map<String, Object> run) {
		assertThat(run.get("startedBy")).as("startedBy").isInstanceOf(Map.class);
		Map<?, ?> startedBy = (Map<?, ?>) run.get("startedBy");
		assertThat(startedBy.get("dueAt")).as("dueAt").isInstanceOf(String.class);
		return (String) startedBy.get("dueAt");
	}

	/// Gives the run record after the end of the run.
	Map<String, Object> awaitTheRunAt(String workflow, String dueAt) {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(dueTimesOf(workflow)).as("the times with a run").contains(dueAt));
		String run = runsOf(workflow).stream()
			.filter(started -> dueTimeOf(started).equals(dueAt))
			.map(started -> (String) started.get("run"))
			.findFirst()
			.orElseThrow();
		return RunRequests.awaitTheEnd(mvc, run);
	}

	void assertStayTheOnlyDueTimesOf(String workflow, String... dueTimes) {
		await().during(TIME_OF_2_LOOKS)
			.atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(dueTimesOf(workflow)).as("the times with a run").containsExactly(dueTimes));
	}

	private String sessionJwt() {
		return LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
	}

}
