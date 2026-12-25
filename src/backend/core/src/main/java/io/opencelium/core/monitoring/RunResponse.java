package io.opencelium.core.monitoring;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.workflow.WorkflowRevision;

/**
 * The JSON form of a run record, as the body of a response. The start of a workflow and the read of a run record give the
 * same form. Each field is in the body, also a field with {@code null}. Each time is in ISO 8601 and in UTC.
 *
 * @param run         the run ID
 * @param workflow    the workflow of the run
 * @param startedBy   who started the run
 * @param requestedAt the time of the request, for example {@code 2030-01-02T02:00:00Z}
 * @param startBefore the latest start time
 * @param state       the state: {@code waiting} or {@code failed}
 * @param endedAt     the end of the run, or {@code null}
 * @param errors      the reasons of a failed run
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "Run", description = "The run record of a run. Each field is in the body, also a field with null.")
public record RunResponse(@Schema(description = "The run ID.") String run,
		@Schema(description = "The workflow of the run, as it was at the start.") Workflow workflow,
		@Schema(description = "Who started the run.") Sender startedBy,
		@Schema(description = "The time of the request that started the run in ISO 8601 and in UTC, for example"
				+ " 2030-01-02T02:00:00Z.") String requestedAt,
		@Schema(description = "The latest start time in ISO 8601 and in UTC. A run that waits at this time is failed. The"
				+ " setting runs.max-wait-minutes at the time of the start gives the length of the wait.")
		String startBefore,
		@Schema(description = "The state of the run: waiting (the run did not start yet) or failed (the run ended with an"
				+ " error, and core does not start it again).") String state,
		@Schema(description = "The end of the run in ISO 8601 and in UTC; null for a run that waits.") String endedAt,
		@Schema(description = "The reasons of a failed run; empty for a run that waits.") List<Reason> errors) {

	public static RunResponse of(RunView run) {
		return new RunResponse(run.run(), Workflow.of(run.workflow()),
				new Sender(run.startedBy().kind(), run.startedBy().username()), run.requestedAt().toString(),
				run.startBefore().toString(), run.state().text(),
				run.endedAt() == null ? null : run.endedAt().toString(),
				run.errors().stream().map(error -> new Reason(error.code(), error.message())).toList());
	}

	/** Without the workflow name and the username: Spring writes the body of a response to the log. */
	@Override
	public String toString() {
		return "RunResponse[run=" + run + ", state=" + state + "]";
	}

	/**
	 * @param key      the workflow key
	 * @param name     the workflow name at the start
	 * @param revision the revision number of the workflow at the start
	 */
	@Schema(name = "RunWorkflow", description = "The workflow of a run. A later change of the workflow does not change"
			+ " these fields.")
	record Workflow(@Schema(description = "The workflow key.") String key,
			@Schema(description = "The workflow name at the start of the run.") String name,
			@Schema(description = "The revision number of the last saved version at the start, which the run uses.")
			long revision) {

		static Workflow of(WorkflowRevision workflow) {
			return new Workflow(workflow.key(), workflow.name(), workflow.revision());
		}

	}

	/**
	 * @param kind     the kind of the sender
	 * @param username the username at the start
	 */
	@Schema(name = "RunSender", description = "Who started a run.")
	record Sender(@Schema(description = "The kind of the sender: user, for an OpenCelium user.") String kind,
			@Schema(description = "The username of the OpenCelium user at the start of the run. It stays after a delete of"
					+ " the OpenCelium user.") String username) {

	}

	/**
	 * @param code    the code of the reason
	 * @param message the reason as a text
	 */
	@Schema(name = "RunError", description = "A reason why a run failed.")
	record Reason(@Schema(description = "The code of the reason: start-too-late (the run did not start before its latest"
			+ " start time).") String code,
			@Schema(description = "The reason as a text for a person. The HTTP client reads the code, not the text.")
			String message) {

	}

}
