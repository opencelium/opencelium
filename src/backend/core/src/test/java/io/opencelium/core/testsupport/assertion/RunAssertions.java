package io.opencelium.core.testsupport.assertion;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.assertj.core.groups.Tuple;
import org.json.JSONException;
import org.skyscreamer.jsonassert.JSONAssert;
import org.skyscreamer.jsonassert.JSONCompareMode;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import tools.jackson.databind.json.JsonMapper;

import io.opencelium.core.testsupport.LoginRequests;
import io.opencelium.core.testsupport.RunRequests;
import io.opencelium.core.testsupport.WorkflowRequests;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The run record of a start, which always waits, the response to a skipped start, and the run record of a later read: of a
 * run that failed at the checks, and of a run whose process ended. It also gives the nodes and the errors of a run record.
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

	/** Asserts that core skipped the start, because another run of the workflow waits or is open. */
	public static void assertSkipped(MvcTestResult start) {
		LoginRequests.assertProblem(start, HttpStatus.CONFLICT, "run-skipped");
		assertThat(start).bodyJson().extractingPath("$.detail").asString().as("the text of the error").isNotBlank();
	}

	/**
	 * Asserts that 1 of 2 starts at the same time gave a run, and that core skipped the other one.
	 *
	 * @return the run ID of the run
	 */
	public static String runOfTheOnlyStart(List<MvcTestResult> starts) {
		assertThat(starts).extracting(start -> start.getResponse().getStatus())
			.as("the status codes of the 2 starts")
			.containsExactlyInAnyOrder(201, 409);
		boolean isTheFirst = starts.getFirst().getResponse().getStatus() == 201;
		assertSkipped(isTheFirst ? starts.getLast() : starts.getFirst());
		return RunRequests.runOf(isTheFirst ? starts.getFirst() : starts.getLast());
	}

	/**
	 * Asserts that the run is failed, as {@link #errorsOfAFailed} examines it, with exactly the errors in any order. Each
	 * error must also have a message, a text that is not blank and that the expected errors leave out.
	 *
	 * @param run            the fields of the run record
	 * @param expectedErrors a JSON array with each field of each error except the field {@code message}
	 */
	public static void assertFailed(Map<String, Object> run, String expectedErrors) throws JSONException {
		List<Map<String, Object>> errors = new ArrayList<>();
		for (Map<String, Object> error : errorsOfAFailed(run)) {
			Map<String, Object> withoutMessage = new LinkedHashMap<>(error);
			assertThat(withoutMessage.remove("message")).as("the message of the error %s", error)
				.isInstanceOfSatisfying(String.class, message -> assertThat(message).isNotBlank());
			errors.add(withoutMessage);
		}
		JSONAssert.assertEquals("the errors of the run without their messages", expectedErrors,
				JSON.writeValueAsString(errors), JSONCompareMode.NON_EXTENSIBLE);
	}

	/**
	 * The errors of a run, which must be failed: its end is a time that is not before the time of the request.
	 *
	 * @param run the fields of the run record
	 */
	public static List<Map<String, Object>> errorsOfAFailed(Map<String, Object> run) {
		assertThat(run).as("the run record").containsEntry("state", "failed");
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

	/**
	 * Asserts that the run failed because its process ended: it has an end, an error for the full run and an error for each
	 * node with an open request. Such a node is failed without a status code. The message of its error tells that the
	 * external system possibly got the request.
	 *
	 * @param run       the fields of the run record
	 * @param openNodes the alias of each node with an open request at the end of the process
	 */
	public static void assertProcessEnded(Map<String, Object> run, String... openNodes) {
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertErrorsOfTheProcess(run, Stream.of(tuple("process-ended", null, null)), openNodes);
	}

	/** Asserts as {@link #assertProcessEnded}, but for a run whose process was down for longer than the longest downtime. */
	public static void assertDowntimeTooLong(Map<String, Object> run, String... openNodes) {
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertErrorsOfTheProcess(run, Stream.of(tuple("downtime-too-long", null, null)), openNodes);
	}

	/** Asserts as {@link #assertProcessEnded}, but for a run that was open during too many crashes of its process. */
	public static void assertTooManyCrashes(Map<String, Object> run, String... openNodes) {
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertErrorsOfTheProcess(run, Stream.of(tuple("too-many-crashes", null, null)), openNodes);
		assertThat(errorsOf(run)).filteredOn(error -> "too-many-crashes".equals(error.get("code")))
			.extracting(error -> (String) error.get("message"))
			.singleElement()
			.asString()
			.as("the message of the error")
			.contains("another run");
	}

	/** Asserts as {@link #assertProcessEnded}, but for a run that cannot continue without its saved data. */
	public static void assertSavedDataNotUsable(Map<String, Object> run, String... openNodes) {
		assertThat(run).as("the run record").containsEntry("state", "failed");
		assertErrorsOfTheProcess(run, Stream.of(tuple("saved-data-not-usable", null, null)), openNodes);
	}

	/** Asserts as {@link #assertProcessEnded}, but for a run that an OpenCelium user stopped before the end of its process. */
	public static void assertStoppedBeforeTheProcessEnded(Map<String, Object> run, String... openNodes) {
		assertThat(run).as("the run record").containsEntry("state", "stopped");
		assertErrorsOfTheProcess(run, Stream.empty(), openNodes);
	}

	private static void assertErrorsOfTheProcess(Map<String, Object> run, Stream<Tuple> errorsOfTheFullRun,
			String... openNodes) {
		assertThat(run.get("endedAt")).as("the end of the run").isNotNull();
		List<Map<String, Object>> errors = errorsOf(run);
		assertThat(errors).as("the errors of the run")
			.extracting(error -> error.get("code"), error -> error.get("alias"), error -> error.get("path"))
			.containsExactlyInAnyOrderElementsOf(Stream
				.concat(errorsOfTheFullRun,
						Stream.of(openNodes).map(alias -> tuple("process-ended", alias, "/draft/nodes/" + alias)))
				.toList());
		assertThat(errors).allSatisfy(error -> {
			assertThat((String) error.get("message")).as("the message of the error").isNotBlank();
			if (error.containsKey("alias")) {
				assertThat((String) error.get("message")).as("the message of the node")
					.contains("external system", "possibly");
			}
		});
		for (String alias : openNodes) {
			assertThat(nodesOf(run).get(alias)).as("the node %s with the open request", alias)
				.containsOnlyKeys("state", "startedAt", "endedAt")
				.containsEntry("state", "failed");
		}
	}

}
