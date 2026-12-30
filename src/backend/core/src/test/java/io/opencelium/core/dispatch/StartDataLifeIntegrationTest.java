package io.opencelium.core.dispatch;

import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import org.bson.Document;
import org.bson.RawBsonDocument;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.tenant.TenantDocuments;
import io.opencelium.core.tenant.TenantRunner;
import io.opencelium.core.testsupport.Bytes;
import io.opencelium.core.testsupport.HttpCalls;
import io.opencelium.core.testsupport.LocalMongo;
import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.LoginRequests.LoggedInUser;
import io.opencelium.core.testsupport.MongoIntegrationTest;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.SettingsRequests;
import io.opencelium.core.testsupport.StoredRuns;
import io.opencelium.core.testsupport.StoredStartData;
import io.opencelium.core.testsupport.StoredWorkflows;
import io.opencelium.core.testsupport.UserRequests;
import io.opencelium.core.testsupport.WebhookCalls;
import io.opencelium.core.testsupport.WebhookCalls.Webhook;
import io.opencelium.core.testsupport.WorkflowRequests;
import io.opencelium.core.testsupport.assertion.RunAssertions;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/// Without the print of a failed request: the body of a make has the access key.
@MongoIntegrationTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
class StartDataLifeIntegrationTest {

	private static final String PARALLEL = "parallel";

	private static final String SKIP = "skip";

	private static final int CALLS_AT_THE_SAME_MOMENT = 8;

	private static final int TEN_MEGABYTES = 10 * 1_048_576;

	private static final Duration LONGEST_WAIT = Duration.ofSeconds(10);

	@TempDir
	static Path dataDir;

	@DynamicPropertySource
	static void properties(DynamicPropertyRegistry registry) {
		LocalMongo.register(registry, StartDataLifeIntegrationTest.class, () -> dataDir);
		registry.add("server.address", () -> HttpCalls.SERVER_ADDRESS);
	}

	@LocalServerPort
	int port;

	@Autowired
	MockMvcTester mvc;

	@Autowired
	MongoTemplate mongo;

	@Autowired
	TenantRunner tenantRunner;

	@Autowired
	TenantDocuments documents;

	@Autowired
	RecordedJobMessages jobMessages;

	private LoggedInUser owner;

	@BeforeEach
	void removeTheDataOfAnotherTestAndHoldTheTurns() {
		mongo.getCollection("settings").deleteMany(new Document());
		StoredStartData.removeEach(mongo);
		owner = LoginRequests.logInANewUser(mvc, tenantRunner, documents);
		RunRequests.holdTheTurns(mvc, jobMessages);
	}

	@AfterEach
	void letTheHeldTurnsGo() {
		StoredRuns.removeEachWithoutATurn(mongo);
		jobMessages.reset();
	}

	@Test
	void theDatabaseHasTheStartDataOfTheTenantButNoReadableValueOfTheCallWhileTheRunWaits() throws Exception {
		Webhook webhook = aWebhook(PARALLEL);
		String host = aValue();
		String event = aValue();
		String title = aValue();

		String run = WebhookCalls.runOf(calls().send("POST", webhook.callPath() + "?host=" + host,
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey(), "X-Event", event), title));

		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data").containsExactly(run);
		assertThat(StoredStartData.find(mongo, run)).as("the stored start data")
			.containsEntry("tenantId", "self-host-tenant");
		for (String value : List.of(host, event, title, webhook.accessKey())) {
			assertThat(collectionsWith(value)).as("the collections with a readable value of the call").isEmpty();
		}
	}

	/// The engine gets no start data for a run of a user, so this run must not wait for any.
	@Test
	void theDatabaseHasStartDataOnlyForTheRunOfTheWebhookWhenTheCallIsEmptyAndAUserStartsAnotherRun() throws Exception {
		String ofTheWebhook = call(aWebhook(PARALLEL));

		String ofTheUser = RunRequests.runOf(RunRequests.start(mvc, owner.sessionJwt(), aWorkflow(PARALLEL)));

		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data").containsExactly(ofTheWebhook);
		jobMessages.letGo();
		assertCompletes(ofTheWebhook);
		assertCompletes(ofTheUser);
	}

	@Test
	void theDatabaseDeletesTheStartDataOneMinuteAfterTheLatestStartTimeOfTheRun() throws Exception {
		SettingsRequests.set(mvc, "runs.max-wait-minutes", "7");
		String run = call(aWebhook(PARALLEL));

		Document index = theOnlyIndexWithAnEndTime();
		String endTime = index.get("key", Document.class).keySet().iterator().next();
		Instant deleted = StoredStartData.find(mongo, run)
			.getDate(endTime)
			.toInstant()
			.plusSeconds(index.get("expireAfterSeconds", Number.class).longValue());

		String startBefore = (String) RunRequests.readAsTheDefaultAdmin(mvc, run).get("startBefore");
		assertThat(Duration.between(Instant.parse(startBefore), deleted)).as("the time after the latest start time")
			.isEqualTo(Duration.ofMinutes(1));
	}

	/// Each quote needs 2 characters in a JSON text, so a JSON text of this body is larger than 1 document of MongoDB.
	@Test
	void theDatabaseHasTheStartDataAndTheRunCompletesWhenTheLargestBodyHasOnlyQuotes() throws Exception {
		SettingsRequests.set(mvc, "webhooks.max-body-size-mb", "10");
		Webhook webhook = aWebhook(PARALLEL);

		String run = WebhookCalls.runOf(calls().send("POST", webhook.callPath(),
				Map.of(WebhookCalls.ACCESS_KEY_HEADER, webhook.accessKey()), "\"".repeat(TEN_MEGABYTES)));

		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data").containsExactly(run);
		jobMessages.letGo();
		assertCompletes(run);
	}

	@Test
	void theDatabaseHasNoStartDataOfTheSecondCallWhenTheWorkflowWithSkipHasAWaitingRun() throws Exception {
		Webhook webhook = aWebhook(SKIP);
		String waiting = call(webhook);

		WebhookCalls.assertProblem(calls().withTheHeader(webhook), 409, "run-skipped");

		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data").containsExactly(waiting);
	}

	/// Some of the calls find no other run and stop only at the write of the run record.
	@Test
	void theDatabaseHasOnlyTheStartDataOfTheStartedRunWhenSeveralCallsWithSkipComeAtTheSameMoment() throws Exception {
		Webhook webhook = aWebhook(SKIP);

		List<CompletableFuture<HttpResponse<String>>> sent = IntStream.range(0, CALLS_AT_THE_SAME_MOMENT)
			.mapToObj(_ -> calls().sendWithTheHeader(webhook))
			.toList();
		List<HttpResponse<String>> calls = sent.stream().map(CompletableFuture::join).toList();

		List<HttpResponse<String>> started = calls.stream().filter(call -> call.statusCode() == 200).toList();
		assertThat(started.size()).as("the calls that started a run").isEqualTo(1);
		assertThat(calls.stream().map(HttpResponse::statusCode).filter(code -> code == 409).count())
			.as("the calls with 409").isEqualTo(CALLS_AT_THE_SAME_MOMENT - 1L);
		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data")
			.containsExactly(WebhookCalls.runOf(started.getFirst()));
	}

	@Test
	void theDatabaseHasNoStartDataOfTheSecondCallWhenTheRunQueueIsFull() throws Exception {
		Webhook webhook = aWebhook(PARALLEL);
		SettingsRequests.set(mvc, "runs.max-waiting", "1");
		String waiting = call(webhook);

		WebhookCalls.assertProblem(calls().withTheHeader(webhook), 429, "too-many-waiting");

		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data").containsExactly(waiting);
	}

	@Test
	void theDatabaseHasNoStartDataOfTheSecondCallWhenItRefusesTheRunRecord() throws Exception {
		Webhook webhook = aWebhook(PARALLEL);
		String waiting = call(webhook);
		StoredRuns.refuseEachWrite(mongo, true);
		try {
			WebhookCalls.assertProblem(calls().withTheHeader(webhook), 500, "start-failed");
		}
		finally {
			StoredRuns.refuseEachWrite(mongo, false);
		}

		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data").containsExactly(waiting);
	}

	@Test
	void theDatabaseHasNoStartDataAfterTheTurnWhenTheRunCompletes() throws Exception {
		String run = aWaitingRunWithStartData();

		jobMessages.letGo();

		assertCompletes(run);
		assertNoStartDataStays();
	}

	enum FailedTurn {

		OWNER_LOCKED("owner-locked"), WORKFLOW_DELETED("workflow-not-found"),
		NO_ENGINE_IN_REACH("transport-not-available");

		private final String code;

		FailedTurn(String code) {
			this.code = code;
		}

	}

	/// No response shows a run without its workflow, so the end of the run comes from the database.
	@ParameterizedTest
	@EnumSource
	void theDatabaseHasNoStartDataAfterTheTurnWhenTheRunFailsAtIt(FailedTurn turn) throws Exception {
		String workflow = aWorkflow(PARALLEL);
		String run = call(WebhookCalls.make(mvc, owner.sessionJwt(), workflow, "link-and-key"));
		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data").containsExactly(run);
		switch (turn) {
			case OWNER_LOCKED -> assertThat(UserRequests.change(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc),
					owner.userId(), "{\"locked\": true}")).as("the lock").hasStatusOk();
			case WORKFLOW_DELETED -> assertThat(mongo.getCollection(StoredWorkflows.COLLECTION)
				.deleteOne(new Document("_id", workflow))
				.getDeletedCount()).as("the deleted workflows").isEqualTo(1L);
			case NO_ENGINE_IN_REACH -> SettingsRequests.set(mvc, "broker.host", "\"rabbit.internal\"");
		}

		jobMessages.letGo();

		Document failed = await().atMost(LONGEST_WAIT)
			.until(() -> StoredRuns.find(mongo, run), stored -> "failed".equals(stored.getString("state")));
		assertThat(failed.getList("errors", Document.class)).extracting(error -> error.getString("code"))
			.as("the error codes of the run").containsExactly(turn.code);
		assertNoStartDataStays();
	}

	@Test
	void theDatabaseHasNoStartDataWhenSomebodyStopsTheWaitingRun() throws Exception {
		String run = aWaitingRunWithStartData();

		assertThat(RunRequests.stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run)).as("the stop")
			.hasStatus(HttpStatus.ACCEPTED);

		assertThat(RunRequests.readAsTheDefaultAdmin(mvc, run)).as("the run record").containsEntry("state", "stopped");
		assertNoStartDataStays();
	}

	@Test
	void theRunFailsWithDataNotReadableWhenItsStartDataIsGoneAtTheTurn() throws Exception {
		String run = call(aWebhook(PARALLEL));
		StoredStartData.remove(mongo, run);

		jobMessages.letGo();

		RunAssertions.assertFailed(RunRequests.awaitTheEnd(mvc, run), "[ { \"code\": \"data-not-readable\" } ]");
		assertThat(jobMessages.runs()).as("the runs with a job message").doesNotContain(run);
	}

	@Test
	void theRunFailsWithDataNotReadableWhenItsStartDataIsACopyOfTheOneOfAnotherRun() throws Exception {
		String first = call(aWebhook(PARALLEL));
		String second = call(aWebhook(PARALLEL));
		StoredStartData.replaceWithACopyOf(mongo, first, second);

		jobMessages.letGo();

		assertCompletes(first);
		RunAssertions.assertFailed(RunRequests.awaitTheEnd(mvc, second), "[ { \"code\": \"data-not-readable\" } ]");
		assertNoStartDataStays();
	}

	private String aWaitingRunWithStartData() throws Exception {
		String run = call(aWebhook(PARALLEL));
		assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data").containsExactly(run);
		return run;
	}

	private void assertCompletes(String run) {
		assertThat(RunRequests.awaitTheEnd(mvc, run)).as("the run record")
			.containsEntry("errors", List.of())
			.containsEntry("state", "completed");
	}

	private void assertNoStartDataStays() {
		await().atMost(LONGEST_WAIT)
			.untilAsserted(() -> assertThat(StoredStartData.runs(mongo)).as("the runs with stored start data")
				.isEmpty());
	}

	private Document theOnlyIndexWithAnEndTime() {
		List<Document> indexes = mongo.getCollection(StoredStartData.COLLECTION)
			.listIndexes()
			.into(new ArrayList<>())
			.stream()
			.filter(index -> index.containsKey("expireAfterSeconds"))
			.toList();
		assertThat(indexes).as("the indexes that delete the start data").hasSize(1);
		return indexes.getFirst();
	}

	private List<String> collectionsWith(String value) {
		byte[] text = value.getBytes(StandardCharsets.UTF_8);
		return mongo.getCollectionNames()
			.stream()
			.filter(name -> mongo.getDb()
				.getCollection(name, RawBsonDocument.class)
				.find()
				.into(new ArrayList<>())
				.stream()
				.anyMatch(stored -> Bytes.contains(bytesOf(stored), text)))
			.toList();
	}

	private static byte[] bytesOf(RawBsonDocument stored) {
		ByteBuffer buffer = stored.getByteBuffer().asNIO();
		byte[] bytes = new byte[buffer.remaining()];
		buffer.get(bytes);
		return bytes;
	}

	private String call(Webhook webhook) throws Exception {
		return WebhookCalls.runOf(calls().withTheHeader(webhook));
	}

	private WebhookCalls calls() {
		return new WebhookCalls(port);
	}

	private Webhook aWebhook(String secondStart) {
		return WebhookCalls.make(mvc, owner.sessionJwt(), aWorkflow(secondStart), "link-and-key");
	}

	private String aWorkflow(String secondStart) {
		ObjectNode workflow = WorkflowFixture.withoutARequest().put("name", "Sync " + UUID.randomUUID());
		workflow.putObject("settings").put("secondStart", secondStart);
		return WorkflowRequests.keyOf(WorkflowRequests.make(mvc, owner.sessionJwt(), workflow.toString()));
	}

	private static String aValue() {
		return "value-" + UUID.randomUUID();
	}

	@TestConfiguration(proxyBeanMethods = false)
	static class RecordTheJobMessages {

		@Bean
		static RecordedJobMessages recordedJobMessages() {
			return new RecordedJobMessages();
		}

	}

}
