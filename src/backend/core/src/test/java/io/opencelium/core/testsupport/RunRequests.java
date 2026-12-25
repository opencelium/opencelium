package io.opencelium.core.testsupport;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The requests of the runs for a full-application test with MockMvc: the start of a workflow, the read of a run record,
 * and the run ID of a start that core kept. {@link WorkflowRequests#fieldsOf(MvcTestResult)} gives the fields of a run
 * record.
 */
public final class RunRequests {

	public static final String PATH = "/api/runs";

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

	/** The run ID in the run record of a start that core kept: the status code is 201. */
	public static String runOf(MvcTestResult start) {
		assertThat(start).as("the start of the workflow").hasStatus(HttpStatus.CREATED);
		Object run = WorkflowRequests.fieldsOf(start).get("run");
		assertThat(run).as("the run ID of the start").isInstanceOf(String.class);
		assertThat((String) run).as("the run ID of the start").isNotBlank();
		return (String) run;
	}

}
