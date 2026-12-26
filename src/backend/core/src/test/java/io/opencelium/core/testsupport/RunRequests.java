package io.opencelium.core.testsupport;

import java.time.Duration;
import java.util.Map;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

/**
 * The requests of the runs for a full-application test with MockMvc: the start of a workflow, the read of a run record,
 * the stop of a run, the wait for the end of a run, and the run ID of a start that core kept.
 * {@link WorkflowRequests#fieldsOf(MvcTestResult)} gives the fields of a run record.
 */
public final class RunRequests {

	public static final String PATH = "/api/runs";

	/** The nodes of a test send their requests to a server in the same process, so a run ends in some milliseconds. */
	private static final Duration LONGEST_RUN = Duration.ofSeconds(5);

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

	/** The run ID in the run record of a start that core kept: the status code is 201. */
	public static String runOf(MvcTestResult start) {
		assertThat(start).as("the start of the workflow").hasStatus(HttpStatus.CREATED);
		Object run = WorkflowRequests.fieldsOf(start).get("run");
		assertThat(run).as("the run ID of the start").isInstanceOf(String.class);
		assertThat((String) run).as("the run ID of the start").isNotBlank();
		return (String) run;
	}

}
