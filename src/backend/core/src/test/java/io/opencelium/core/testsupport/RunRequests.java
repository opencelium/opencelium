package io.opencelium.core.testsupport;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Phaser;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.node.ObjectNode;

import io.opencelium.core.testsupport.fake.FakeExternalSystem;
import io.opencelium.core.testsupport.fake.RecordedJobMessages;
import io.opencelium.core.testsupport.fixture.WorkflowFixture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The requests of the runs for a full-application test with MockMvc: the start of a workflow, the read of a run record,
 * the stop of a run, the wait for the end of a run, and the run ID of a start that core kept.
 * {@link WorkflowRequests#fieldsOf(MvcTestResult)} gives the fields of a run record.
 * <p>
 * A successful start always gives a waiting run. {@link #startAndAwaitTheEnd} starts a workflow and gives the run record
 * that shows the result of the checks. {@link #holdTheTurns} lets the runs of later starts wait without a turn.
 */
public final class RunRequests {

	public static final String PATH = "/api/runs";

	/**
	 * From the start to the end of a run, with its turn. The checks and the data of a workflow with some megabytes need most
	 * of this time. The nodes of a test send their requests to a server in the same process, which needs some milliseconds.
	 */
	private static final Duration LONGEST_RUN = Duration.ofSeconds(15);

	/** The response of a start waits for no turn and for no engine. */
	private static final Duration LONGEST_START = Duration.ofSeconds(5);

	/** Core makes only this number of job messages at the same time. */
	private static final int TURNS_AT_THE_SAME_TIME = 2;

	/** More than {@link #TURNS_AT_THE_SAME_TIME}, because another core instance can take some of the runs. */
	private static final int MOST_STARTS_FOR_A_HOLD = 10;

	private static final Set<Object> END_STATES = Set.of("completed", "failed", "stopped");

	private RunRequests() {
	}

	/**
	 * A start of the workflow with the workflow key: a {@code POST} request without a body, with the session JWT as the
	 * bearer token.
	 */
	public static MvcTestResult start(MockMvcTester mvc, String sessionJwt, String workflowKey) {
		return mvc.post().uri(WorkflowRequests.PATH + "/{key}/runs", workflowKey)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt).exchange();
	}

	/**
	 * Makes the workflow for the default admin of the setup, with a workflow name of its own and with the URL of the external
	 * system in place of {@code https://api.example.com}. Then it starts the workflow and gives the run ID.
	 */
	public static String makeAndStart(MockMvcTester mvc, ObjectNode workflow, FakeExternalSystem external) {
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String key = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				workflow.put("name", "Sync " + UUID.randomUUID())
					.toString()
					.replace("https://api.example.com", external.url())));
		return runOf(start(mvc, sessionJwt, key));
	}

	/**
	 * Starts the workflow 1 time through each core instance, all at the same moment.
	 *
	 * @param instances each entry sends 1 start to its core instance; the same instance can be in the list 2 times
	 * @return the response of each start, in the order of the list
	 */
	public static List<MvcTestResult> startAtTheSameMoment(List<MockMvcTester> instances, String sessionJwt,
			String workflowKey) {
		Phaser sameMoment = new Phaser(instances.size());
		List<CompletableFuture<MvcTestResult>> starts = instances.stream()
			.map(instance -> CompletableFuture.supplyAsync(() -> {
				sameMoment.arriveAndAwaitAdvance();
				return start(instance, sessionJwt, workflowKey);
			}, Thread::startVirtualThread))
			.toList();
		return starts.stream().map(CompletableFuture::join).toList();
	}

	/** A read of the run record with the run ID, with the session JWT as the bearer token. */
	public static MvcTestResult read(MockMvcTester mvc, String sessionJwt, String run) {
		return mvc.get().uri(PATH + "/{run}", run).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/** A stop of the run: a {@code POST} request without a body, with the session JWT as the bearer token. */
	public static MvcTestResult stop(MockMvcTester mvc, String sessionJwt, String run) {
		return mvc.post().uri(PATH + "/{run}/stop", run).header(HttpHeaders.AUTHORIZATION, "Bearer " + sessionJwt)
			.exchange();
	}

	/** Core must accept the stop: the run waits or is open. */
	public static void stopAsTheDefaultAdmin(MockMvcTester mvc, String run) {
		assertThat(stop(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run)).as("the stop of the run")
			.hasStatus(HttpStatus.ACCEPTED);
	}

	/**
	 * The fields of the run record, which core must find. The default admin of the setup logs in for this read, so the clock
	 * of the application can move between 2 reads.
	 */
	public static Map<String, Object> readAsTheDefaultAdmin(MockMvcTester mvc, String run) {
		MvcTestResult read = read(mvc, LoginRequests.sessionJwtOfTheDefaultAdmin(mvc), run);
		assertThat(read).as("the read of the run").hasStatusOk();
		return WorkflowRequests.fieldsOf(read);
	}

	/**
	 * Waits until the run is completed, failed or stopped, and gives the fields of its run record. The default admin of the
	 * setup reads it.
	 */
	public static Map<String, Object> awaitTheEnd(MockMvcTester mvc, String run) {
		return await().atMost(LONGEST_RUN)
			.until(() -> readAsTheDefaultAdmin(mvc, run), fields -> END_STATES.contains(fields.get("state")));
	}

	/**
	 * Starts the workflow, which must give a run, and waits until the run is completed, failed or stopped. Gives the fields
	 * of its run record then: an error of the checks shows only in such a later read.
	 *
	 * @param sessionJwt the session JWT of the sender; the default admin of the setup reads the run record
	 */
	public static Map<String, Object> startAndAwaitTheEnd(MockMvcTester mvc, String sessionJwt, String workflowKey) {
		return awaitTheEnd(mvc, runOf(start(mvc, sessionJwt, workflowKey)));
	}

	/**
	 * Takes the 2 turns that core gives at the same time, with 2 runs whose job messages the transport holds. So the run of
	 * each later start waits without a turn, until {@link RecordedJobMessages#letGo()} or
	 * {@link RecordedJobMessages#reset()}. The 2 runs then go on to their end, and they send no request.
	 *
	 * @param mvc         sends its requests to the core instance whose turns this call takes
	 * @param jobMessages the record of the same core instance
	 */
	public static void holdTheTurns(MockMvcTester mvc, RecordedJobMessages jobMessages) {
		jobMessages.hold();
		String sessionJwt = LoginRequests.sessionJwtOfTheDefaultAdmin(mvc);
		String workflow = WorkflowRequests.keyOf(WorkflowRequests.make(mvc, sessionJwt,
				WorkflowFixture.withoutARequest().put("name", "Hold " + UUID.randomUUID()).toString()));
		for (int starts = 0; jobMessages.held() < TURNS_AT_THE_SAME_TIME && starts < MOST_STARTS_FOR_A_HOLD; starts++) {
			int before = jobMessages.held();
			CompletableFuture<String> start = startOnAnotherThread(mvc, sessionJwt, workflow);
			await().atMost(LONGEST_RUN)
				.until(() -> jobMessages.held() > before
						|| start.isDone() && END_STATES.contains(readAsTheDefaultAdmin(mvc, start.join()).get("state")));
		}
		assertThat(jobMessages.held()).as("the held job messages").isEqualTo(TURNS_AT_THE_SAME_TIME);
	}

	/**
	 * Starts the workflow while the transport holds each job message, and gives the run ID. The start must give a run without
	 * a wait for the transport. When it waits, this call lets the held job messages go on and fails.
	 */
	public static String startDuringAHold(MockMvcTester mvc, RecordedJobMessages jobMessages, String sessionJwt,
			String workflow) {
		CompletableFuture<String> start = startOnAnotherThread(mvc, sessionJwt, workflow);
		try {
			assertThat(start).as("the response of a start while the transport holds the job message")
				.succeedsWithin(LONGEST_START);
		}
		catch (AssertionError waits) {
			jobMessages.letGo();
			throw waits;
		}
		return start.join();
	}

	private static CompletableFuture<String> startOnAnotherThread(MockMvcTester mvc, String sessionJwt,
			String workflow) {
		return CompletableFuture.supplyAsync(() -> runOf(start(mvc, sessionJwt, workflow)),
				Thread::startVirtualThread);
	}

	/** The run ID in the run record of a start that core kept: the status code is 201. */
	public static String runOf(MvcTestResult start) {
		assertThat(start).as("the start of the workflow").hasStatus(HttpStatus.CREATED);
		Object run = WorkflowRequests.fieldsOf(start).get("run");
		assertThat(run).as("the run ID of the start").isInstanceOf(String.class);
		assertThat((String) run).as("the run ID of the start").isNotBlank();
		return (String) run;
	}

}
