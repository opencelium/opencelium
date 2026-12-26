package io.opencelium.core.testsupport.assertion;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONException;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.testsupport.WorkflowRequests;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The 2 results of a start that core kept: a run record that waits, and a run record that failed at the checks before
 * the run. The 2 results have the status code 201. For the run record of a read, it also gives the nodes and the errors.
 */
public final class RunAssertions {

	/**
	 * The errors, without their messages, of a workflow of
	 * {@link io.opencelium.core.testsupport.fixture.WorkflowFixture#withEachNodeType(String, String)} whose owner can use
	 * none of the 2 connectors.
	 */
	public static final String NO_CONNECTOR_IS_USABLE = """
			[
			  { "code": "connector-not-usable", "alias": "getTickets_1", "path": "/draft/nodes/getTickets_1/connector" },
			  { "code": "connector-not-usable", "alias": "createCI_1", "path": "/draft/nodes/createCI_1/connector" },
			  { "code": "connector-not-usable", "alias": "updateTicket_1",
			    "path": "/draft/nodes/updateTicket_1/connector" }
			]
			""";

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private RunAssertions() {
	}

	/** Asserts that the start gave a run that waits, without an end and without an error. */
	public static void assertWaiting(MvcTestResult start) {
		assertThat(start).as("the start of the workflow").hasStatus(HttpStatus.CREATED);
		assertThat(WorkflowRequests.fieldsOf(start)).as("the run record of the start")
			.containsEntry("state", "waiting")
			.containsEntry("errors", List.of())
			.containsEntry("endedAt", null);
	}

	/**
	 * Asserts that the start gave a failed run, as {@link #errorsOfAFailed} examines it, with exactly the errors in any
	 * order. Each error must also have a message, a text that is not blank and that the expected errors leave out.
	 *
	 * @param expectedErrors a JSON array with each field of each error except the field {@code message}
	 */
	public static void assertFailed(MvcTestResult start, String expectedErrors) throws JSONException {
		List<Map<String, Object>> errors = new ArrayList<>();
		for (Map<String, Object> error : errorsOfAFailed(start)) {
			Map<String, Object> withoutMessage = new LinkedHashMap<>(error);
			assertThat(withoutMessage.remove("message")).as("the message of the error %s", error)
				.isInstanceOfSatisfying(String.class, message -> assertThat(message).isNotBlank());
			errors.add(withoutMessage);
		}
		JSONAssert.assertEquals("the errors of the run without their messages", expectedErrors,
				JSON.writeValueAsString(errors), JSONCompareMode.NON_EXTENSIBLE);
	}

	/**
	 * The errors of a start, which must give a run that is already failed: its end is a time that is not before the time of
	 * the request.
	 */
	public static List<Map<String, Object>> errorsOfAFailed(MvcTestResult start) {
		assertThat(start).as("the start of the workflow").hasStatus(HttpStatus.CREATED);
		Map<String, Object> run = WorkflowRequests.fieldsOf(start);
		assertThat(run).as("the run record of the start").containsEntry("state", "failed");
		assertThat(run.get("endedAt")).as("the end of the run").isInstanceOf(String.class);
		assertThat(Instant.parse((String) run.get("endedAt"))).as("the end of the run")
			.isAfterOrEqualTo(Instant.parse((String) run.get("requestedAt")));
		return errorsOf(run);
	}

	/**
	 * The fields of each node of a run, by the alias of the node. The run must have nodes, thus its preparation ended.
	 *
	 * @param run the fields of the run record
	 */
	@SuppressWarnings("unchecked")
	public static Map<String, Map<String, Object>> nodesOf(Map<String, Object> run) {
		assertThat(run.get("nodes")).as("the nodes of the run").isInstanceOf(Map.class);
		return (Map<String, Map<String, Object>>) run.get("nodes");
	}

	/**
	 * The fields of each error of a run; empty for a run without an error.
	 *
	 * @param run the fields of the run record
	 */
	@SuppressWarnings("unchecked")
	public static List<Map<String, Object>> errorsOf(Map<String, Object> run) {
		assertThat(run.get("errors")).as("the errors of the run").isInstanceOf(List.class);
		return (List<Map<String, Object>>) run.get("errors");
	}

	/**
	 * The fields of the only error of a run, which must have a message.
	 *
	 * @param run the fields of the run record
	 */
	public static Map<String, Object> singleErrorOf(Map<String, Object> run) {
		List<Map<String, Object>> errors = errorsOf(run);
		assertThat(errors).as("the errors of the run").hasSize(1);
		assertThat((String) errors.getFirst().get("message")).as("the message of the error").isNotBlank();
		return errors.getFirst();
	}

}
