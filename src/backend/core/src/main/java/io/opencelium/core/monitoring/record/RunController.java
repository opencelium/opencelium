package io.opencelium.core.monitoring.record;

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
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.monitoring.RunResponse;

@RestController
@Tag(name = "Runs", description = "The run records of the workflows. A run record shows the state of a run and of each"
		+ " of its nodes, and the reasons of a failed run.")
class RunController {

	private static final String RUN_PATH = ApiPath.PREFIX + "/runs/{run}";

	private static final Log log = LogFactory.getLog(RunController.class);

	private final StoredRunService runs;

	RunController(StoredRunService runs) {
		this.runs = runs;
	}

	@GetMapping(RUN_PATH)
	@Operation(summary = "Read a run",
			description = "Gives the run record to each OpenCelium user with the access level view or higher on the workflow"
					+ " of the run. The start of a run gives no access to its run record. The username of the sender, the"
					+ " name of the schedule and the name of the webhook are those of the start."
					+ " A new run waits for its turn until a place for an open run is free. With a broker connection in the"
					+ " settings, this is a place on a worker, and waitReason shows why the run waits. At the"
					+ " turn, core reads the last saved version of the workflow, and the run record then shows the workflow"
					+ " name and the revision number of this version. Core also examines the OpenCelium user who started the"
					+ " run, the owner of the workflow, the connector of each node, the global variables and the stop"
					+ " scripts of an old template file."
					+ " With an error, the run is failed with all errors together, 100 or less."
					+ " The state is that of the time of the read: a run that did not get"
					+ " its turn before its latest start time is failed with the code start-too-late, and its end is the"
					+ " latest start time. With a broker connection, the message of this error names the reason of the wait"
					+ " when core examines the run at most 1 minute after this time. The engine gives the same code to a run"
					+ " that had its turn and did not start before this time. When the process of core ends during a run,"
					+ " with or without a planned stop, the"
					+ " next start of core on the same data directory continues the run, and restarts counts this. No finished"
					+ " node and no finished round executes again, an open loop continues with its open rounds, and a node"
					+ " with split with its next request. A list with pages starts again from its first page. An open GET"
					+ " request goes out again. Each other open request goes out again only with a try that remains in the"
					+ " retry of the node; else the node fails with the code request-lost, and the onError of the node and of"
					+ " its split applies. A run with a stop by an"
					+ " OpenCelium user is stopped then, and it shows as stopped also without a start, after 5 minutes"
					+ " without its process. A run waits for such a start as long as the setting runs.max-downtime-hours"
					+ " at the time of its turn gives. After that, it is failed with the code downtime-too-long, and no"
					+ " later start continues it. At the next start, core deletes saved data that is damaged or not"
					+ " readable. A run without saved data is failed with the code saved-data-not-usable when it started,"
					+ " and with the code process-ended when it did not start. A run fails with the code too-many-crashes"
					+ " when its process crashed as many times as the setting runs.max-crashes gives while the run was"
					+ " open; the setting of the time of its turn counts, and a planned stop is no crash. While core cannot"
					+ " write the working file, for example on a full disk, it fails the open runs with"
					+ " saved-data-not-usable. It then starts no run until it can write again and the disk has 32 MB of"
					+ " free space."
					+ " A run that ended keeps its end and its errors."
					+ " The engine examines the full workflow before the first request of a run."
					+ " With 1 mistake or more, the run is failed with all of them, 100 or less, and it sends nothing."
					+ " Then the nodes execute in sequence. After a node with an error, no later node starts, and the run is"
					+ " failed with the errors of this node. But after a failed request of a node with the onError continue,"
					+ " the next node starts, and the errors of the run have the error at its end. After the last node, the"
					+ " run is completed. After a stop by an"
					+ " OpenCelium user, an open request or script comes to its end, no other request goes out, no other"
					+ " script starts, and the run is stopped."
					+ " The same applies at the end of the longest run time, and the run is then failed with the code"
					+ " run-too-long. The time starts with startedAt. A stop that prevents nothing, for example because the last"
					+ " request is already open, does not change the state of the run."
					+ " The concurrency of a loop is the largest number of its rounds that are open at the same time. Without"
					+ " it, only 1 round is open. The engine runs a script only with a script engine in the installation."
					+ " Without one, a run of a workflow with a script is failed before its first request."
					+ " After the delete of the workflow, its run records do not exist for"
					+ " any OpenCelium user.")
	@ApiResponse(responseCode = "200", description = "The run record.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = RunResponse.class)))
	@ApiResponse(responseCode = "404", description = "run-not-found: no run has the run ID, the OpenCelium user has no"
			+ " access to the workflow of the run, or the workflow is deleted.")
	@ApiResponse(responseCode = "500", description = "read-failed: the read ended with an unexpected error.")
	ResponseEntity<?> read(@AuthenticationPrincipal UserPrincipal principal,
			@Parameter(description = "The run ID.") @PathVariable String run) {
		try {
			return runs.read(principal, run)
				.<ResponseEntity<?>>map(found -> ResponseEntity.ok(RunResponse.of(found)))
				.orElseGet(RunReadError.NOT_FOUND::response);
		}
		catch (RuntimeException failure) {
			// Only the class: the text of the exception can hold a value of the database.
			log.error("The read of a run failed with an exception of the class " + failure.getClass().getName() + ".");
			return RunReadError.READ_FAILED.response();
		}
	}

}
