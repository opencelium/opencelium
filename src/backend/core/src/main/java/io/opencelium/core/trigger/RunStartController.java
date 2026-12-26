package io.opencelium.core.trigger;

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
import io.opencelium.core.dispatch.RunStartService;
import io.opencelium.core.dispatch.StartsBusyException;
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
@Tag(name = "Run start", description = "The start of a workflow by an OpenCelium user. Each start makes 1 run with its own"
		+ " run record.")
class RunStartController {

	private static final String START_PATH = ApiPath.PREFIX + "/workflows/{key}/runs";

	private static final Log log = LogFactory.getLog(RunStartController.class);

	private final RunStartService starts;

	RunStartController(RunStartService starts) {
		this.starts = starts;
	}

	@PostMapping(START_PATH)
	@Operation(summary = "Start a workflow",
			description = "Starts the last saved version of the workflow and gives the run record of the new run. The request"
					+ " has no body. The OpenCelium user needs the access level execute on the workflow, no role, and no"
					+ " access level on its connectors and its global variables. The run uses the access levels of the"
					+ " owner of the workflow, whoever starts it. Core examines the owner and the connector of each node"
					+ " before the run. With an error, the run is failed at once, and the run record has all errors"
					+ " together, 100 or less. The run is also failed at once when its data or its job message is above its"
					+ " limit, when the job messages of all waiting runs together are above their limit, when the settings"
					+ " have a broker connection, which core cannot use yet, and when core cannot read or decrypt a secret"
					+ " of a connector. Core does not start a failed run again."
					+ " Without an error, the run waits for its"
					+ " start until its latest start time, which the setting runs.max-wait-minutes gives. A later change"
					+ " of the setting does not change it. The response has the run record from before the engine got the"
					+ " run. When the engine refuses the run a moment later, for example because of a mistake in the"
					+ " workflow, only a read of the run record shows it. A"
					+ " sender that was deleted after its login gets the answer to a request without a valid token.")
	@ApiResponse(responseCode = "201", description = "The run record of the new run, also for a run that failed before it"
			+ " could wait for its start: the field state tells the 2 cases apart.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = RunResponse.class)))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " execute on the workflow. Also for a tenant admin who is not the owner of the workflow, and who is locked"
			+ " or lost the role ADMIN after its login.")
	@ApiResponse(responseCode = "404", description = "workflow-not-found: no workflow has the key, or the OpenCelium user"
			+ " has no access to it.")
	@ApiResponse(responseCode = "500", description = "start-failed: the start ended with an unexpected error. Core can"
			+ " have kept the run record, or not.")
	@ApiResponse(responseCode = "503", description = "starts-busy: core does only a few starts at the same time, and no"
			+ " place got free in some seconds. Core kept no run record. The response is the same for each workflow key,"
			+ " because core did not read the workflow. The same request can succeed later.")
	ResponseEntity<?> start(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The workflow key.") @PathVariable String key) {
		try {
			return starts.start(principal, key)
				.<ResponseEntity<?>>map(run -> ResponseEntity.status(HttpStatus.CREATED).body(RunResponse.of(run)))
				.orElseGet(RunStartError.WORKFLOW_NOT_FOUND::response);
		}
		catch (AuthenticationException | AccessDeniedException refused) {
			throw refused;
		}
		catch (StartsBusyException _) {
			return RunStartError.STARTS_BUSY.response();
		}
		catch (RuntimeException failure) {
			log.error("The start of a workflow failed with an exception of the class " + failure.getClass().getName()
					+ ".");
			return RunStartError.START_FAILED.response();
		}
	}

}
