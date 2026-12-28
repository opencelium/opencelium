package io.opencelium.core.trigger.request;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.dispatch.RunStartResult;
import io.opencelium.core.dispatch.RunStartService;
import io.opencelium.core.monitoring.RunResponse;

/**
 * The endpoint of the start of a workflow by an OpenCelium user. It makes 1 call of {@link RunStartService}, which holds
 * the rules, and changes the result into a response. A session JWT is sufficient, and the access level {@code execute} on
 * the workflow is necessary. The endpoint reads no body.
 * <p>
 * The refusals of the access control leave the method, and the security filter chain answers them: an access level that is
 * too low and a tenant admin that is locked or lost its role after its login get the status code 403, and a sender that
 * was deleted after its login gets the answer to a request without a valid token. Each other unexpected error gets the
 * error {@code start-failed}. The log line holds only the class of the exception, because its text can hold a value of
 * the database.
 */
@RestController
@Tag(name = "Run start", description = "The start of a workflow by an OpenCelium user. Each successful start makes 1 run"
		+ " with its own run record.")
class RunStartController {

	private static final String START_PATH = ApiPath.PREFIX + "/workflows/{key}/runs";

	private static final Log log = LogFactory.getLog(RunStartController.class);

	private final RunStartService starts;

	RunStartController(RunStartService starts) {
		this.starts = starts;
	}

	@PostMapping(START_PATH)
	@Operation(summary = "Start a workflow",
			description = "Makes a new run of the workflow and gives its run record. The request has no body. The OpenCelium"
					+ " user needs the access level execute on the workflow, no role, and no access level on its connectors"
					+ " and its global variables. The new run always waits for its turn, and this response does not wait for"
					+ " it. The run that waits longest gets its turn first, as soon as a place is free. A run uses 1 place"
					+ " from its turn to its end, and the setting runs.max-parallel gives the number of the places."
					+ " In the cloud mode, the setting runs.max-parallel-per-tenant also limits the open runs of the tenant."
					+ " A run above this limit waits, also while a place is free."
					+ " With the choice skip in the settings of the workflow, a start gives no run while another run of the"
					+ " workflow waits or is open."
					+ " Only a limited number of runs can wait at the same time. The setting runs.max-waiting gives the"
					+ " limit for all runs of the tenant, and runs.max-waiting-per-workflow the limit for the runs of 1"
					+ " workflow. A run that got its turn, that ended or that passed its latest start time does not count."
					+ " At its turn, the run uses the last saved version of the workflow, and the access levels of the"
					+ " owner of the workflow, whoever starts it. Core examines the sender, the owner, the connector of"
					+ " each node and the global variables then, and gives the run to the engine. So only a later read of"
					+ " the run record shows an error of the run, for example a locked sender, a connector that the owner"
					+ " cannot use, a mistake in the workflow, a job message above its limit, or a broker connection in the"
					+ " settings, which core cannot use yet. Core does not start a failed run again. A run that did not"
					+ " start before its latest start time is failed. The setting runs.max-wait-minutes gives this time, and"
					+ " a later change of the setting does not change it. A sender that was deleted after its login gets the"
					+ " answer to a request without a valid token.")
	@ApiResponse(responseCode = "201", description = "The run record of the new run, with the state waiting and without a"
			+ " revision number of the workflow.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = RunResponse.class)))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " execute on the workflow. Also for a tenant admin who is not the owner of the workflow, and who is locked"
			+ " or lost the role ADMIN after its login.")
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium user"
			+ " has no access to it.")
	@ApiResponse(responseCode = "409", description = "run-skipped: another run of the workflow waits or is open, and the"
			+ " last saved version of the workflow has the choice skip for its second start. Core did not keep a run record."
			+ " A later start can be successful, after the end of that run.")
	@ApiResponse(responseCode = "429", description = "too-many-waiting: the most permitted runs of the tenant or of the"
			+ " workflow wait for their turn. The text names the setting and its limit. When the 2 limits are reached, it"
			+ " names the one of the tenant. Core did not keep a run record, and a later start can be successful.")
	@ApiResponse(responseCode = "500", description = "start-failed: the start ended with an unexpected error. Core can"
			+ " have kept the run record, or not.")
	ResponseEntity<?> start(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The workflow key.") @PathVariable String key) {
		try {
			return switch (starts.start(principal, key)) {
				case RunStartResult.Started started ->
					ResponseEntity.status(HttpStatus.CREATED).body(RunResponse.of(started.run()));
				case RunStartResult.NotFound _ -> RunStartError.WORKFLOW_NOT_FOUND.response();
				case RunStartResult.Skipped _ -> RunStartError.RUN_SKIPPED.response();
				case RunStartResult.QueueFull full ->
					RunStartError.TOO_MANY_WAITING.responseWithLimit(full.setting(), full.limit());
			};
		}
		catch (AuthenticationException | AccessDeniedException refused) {
			throw refused;
		}
		catch (RuntimeException failure) {
			log.error("The start of a workflow failed with an exception of the class " + failure.getClass().getName()
					+ ".");
			return RunStartError.START_FAILED.response();
		}
	}

}
