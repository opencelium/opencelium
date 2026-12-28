package io.opencelium.core.trigger.request;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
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
import io.opencelium.core.dispatch.RunStopResult;
import io.opencelium.core.dispatch.RunStopService;
import io.opencelium.core.monitoring.RunResponse;

/**
 * The endpoint of the stop of a run by an OpenCelium user. It makes 1 call of {@link RunStopService}, which holds the
 * rules, and changes the result into a response. A session JWT is sufficient, and the access level {@code execute} on the
 * workflow of the run is necessary. The endpoint reads no body.
 * <p>
 * The refusals of the access control leave the method, and the security filter chain answers them, the same as at a start.
 * Each other unexpected error gets the error {@code stop-failed}. The log line holds only the class of the exception,
 * because its text can hold a value of the database.
 */
@RestController
@Tag(name = "Run stop", description = "The stop of a run by an OpenCelium user.")
class RunStopController {

	private static final String STOP_PATH = ApiPath.PREFIX + "/runs/{run}/stop";

	private static final Log log = LogFactory.getLog(RunStopController.class);

	private final RunStopService stops;

	RunStopController(RunStopService stops) {
		this.stops = stops;
	}

	@PostMapping(STOP_PATH)
	@Operation(summary = "Stop a run",
			description = "Stops a run that did not end, and gives its run record. The request has no body. The OpenCelium"
					+ " user needs the access level execute on the workflow of the run and no role. It can stop a run that"
					+ " another OpenCelium user started. A run that waits for its turn is stopped at once. For each other"
					+ " run, the response does not wait for the end of the run. The engine starts"
					+ " no new node and no new script, and it sends no new request, also no request for the next page of a"
					+ " list. An open request comes to its end, because nobody knows if the external system already did its"
					+ " work. An open script comes to its end too, and then the run is stopped. A run that had its turn and"
					+ " waits for the engine is stopped without a request. When the"
					+ " stop comes too late to prevent something, the run ends as usual and its run record keeps the stop. A"
					+ " second stop of a run that did not end gives the same response, and the run record keeps the first"
					+ " sender. A sender that was deleted after its login gets the answer to a request without a valid"
					+ " token.")
	@ApiResponse(responseCode = "202", description = "The run record with the first stop. A run that waited for its turn"
			+ " has the state stopped in it. Each other run can still wait or be open, and a read of the run shows its"
			+ " end.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = RunResponse.class)))
	@ApiResponse(responseCode = "403", description = "access-denied: the OpenCelium user has an access level below"
			+ " execute on the workflow of the run, also when the run ended. Also for a tenant admin who is not the owner of"
			+ " the workflow, and who is locked or lost the role ADMIN after its login.")
	@ApiResponse(responseCode = "404", description = "run-not-found: no run has the run ID, the OpenCelium user has no"
			+ " access to the workflow of the run, or the workflow is deleted.")
	@ApiResponse(responseCode = "409", description = "run-ended: the run ended before the stop, also at its latest start"
			+ " time. Its run record did not change.")
	@ApiResponse(responseCode = "500", description = "stop-failed: the stop ended with an unexpected error. Core can have"
			+ " kept the stop in the run record, or not. The same request gives the stop to the engine again.")
	ResponseEntity<?> stop(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The run ID.") @PathVariable String run) {
		try {
			return switch (stops.stop(principal, run)) {
				case RunStopResult.Accepted accepted -> ResponseEntity.accepted().body(RunResponse.of(accepted.run()));
				case RunStopResult.NotFound _ -> RunStopError.RUN_NOT_FOUND.response();
				case RunStopResult.Ended _ -> RunStopError.RUN_ENDED.response();
			};
		}
		catch (AuthenticationException | AccessDeniedException refused) {
			throw refused;
		}
		catch (RuntimeException failure) {
			log.error("The stop of a run failed with an exception of the class " + failure.getClass().getName() + ".");
			return RunStopError.STOP_FAILED.response();
		}
	}

}
