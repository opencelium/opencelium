package io.opencelium.core.workers.list;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

import io.opencelium.core.authz.InstallationAdminOnly;
import io.opencelium.core.config.ApiPath;
import io.opencelium.core.workers.broker.BrokerConnectionService;
import io.opencelium.core.workers.broker.BrokerStatus;

/// Not final, and no final endpoint method: the method security examines the rule in a subclass that Spring makes.
@RestController
@InstallationAdminOnly
@Tag(name = "Workers", description = "The worker list of the installation. It also tells if the core instance that gets"
		+ " the request has a connection to RabbitMQ. Each request needs the permission rule installation admin.")
class WorkersController {

	private static final String PATH = ApiPath.PREFIX + "/workers";

	private static final String SENDER_NOT_STORED = " A sender that the database does not hold any more, for example"
			+ " because the OpenCelium user was deleted after its login, gets the answer to a request without a valid"
			+ " token.";

	private static final String NOT_FOUND_TEXT = "worker-not-found: the worker list has no worker with the worker ID.";

	private static final String ID_TEXT = "The worker ID.";

	private final BrokerConnectionService broker;

	private final WorkerService workers;

	WorkersController(BrokerConnectionService broker, WorkerService workers) {
		this.broker = broker;
		this.workers = workers;
	}

	@GetMapping(PATH)
	@Operation(summary = "Read the worker list",
			description = "Gives the added workers and the new ones, and the state of the connection to RabbitMQ of the"
					+ " core instance that gets the request. Each core instance gives the same workers. A new worker sends"
					+ " its heartbeat, and no admin added it. It leaves the list 24 hours after its last heartbeat, and the"
					+ " list takes 100 new workers or less. An added worker stays until an admin removes it. Core connects"
					+ " with the broker settings, and tries again until it has a connection." + SENDER_NOT_STORED)
	@ApiResponse(responseCode = "200", description = "The worker list.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkerList.class)))
	WorkerList list() {
		return new WorkerList(Broker.of(broker.status()), workers.list().stream().map(Worker::of).toList());
	}

	@PostMapping(PATH + "/{id}/add")
	@Operation(summary = "Add a worker",
			description = "Adds a new worker of the list and sends it the public key of core. The worker is online when it"
					+ " keeps this key, and it keeps only the first one that it gets. Without a connection to RabbitMQ,"
					+ " core sends the key later, as the answer to a heartbeat. A second add changes nothing. Core writes 1"
					+ " line at the level INFO to the application log for each add, with the username of the admin and the"
					+ " worker name." + SENDER_NOT_STORED)
	@ApiResponse(responseCode = "204", description = "The worker is added, by this request or by an earlier one.")
	@ApiResponse(responseCode = "404", description = NOT_FOUND_TEXT)
	@ApiResponse(responseCode = "409", description = "worker-name-not-unique: another worker of the list, new or added,"
			+ " has the same name. Upper-case letters, the Unicode form of a character and the number of spaces in a row"
			+ " make no difference. Core changes nothing.")
	ResponseEntity<?> add(@Parameter(description = ID_TEXT) @PathVariable String id,
			@Parameter(hidden = true) Authentication sender) {
		return switch (workers.add(sender.getName(), id)) {
			case AddResult.Added _ -> ResponseEntity.noContent().build();
			case AddResult.NotFound _ -> WorkerError.WORKER_NOT_FOUND.response();
			case AddResult.NameNotUnique _ -> WorkerError.NAME_NOT_UNIQUE.response();
		};
	}

	@DeleteMapping(PATH + "/{id}")
	@Operation(summary = "Remove a worker",
			description = "Removes a new or an added worker from the list, and core keeps nothing of it. A worker that"
					+ " still sends its heartbeat is then a new one. It still keeps the public key of this core. Core writes"
					+ " 1 line at the level INFO to the application log for each remove, with the username of the admin and"
					+ " the worker name." + SENDER_NOT_STORED)
	@ApiResponse(responseCode = "204", description = "The worker is removed.")
	@ApiResponse(responseCode = "404", description = NOT_FOUND_TEXT)
	ResponseEntity<?> remove(@Parameter(description = ID_TEXT) @PathVariable String id,
			@Parameter(hidden = true) Authentication sender) {
		return workers.remove(sender.getName(), id) ? ResponseEntity.noContent().build()
				: WorkerError.WORKER_NOT_FOUND.response();
	}

	@Schema(name = "WorkerList", description = "The worker list of the installation.")
	record WorkerList(@Schema(description = "The connection to RabbitMQ.") Broker broker,
			@Schema(description = "Each worker of the list.") List<Worker> workers) {

	}

	@Schema(name = "WorkerListEntry", description = "A worker of the list. Its keys identify it, so 2 workers can have"
			+ " the same name.")
	record Worker(@Schema(description = "The worker ID.") String id,
			@Schema(description = "The worker name.") String name,
			@Schema(description = "The version of the worker.") String version,
			@Schema(description = "new: the worker sends its heartbeat, and no admin added it. online: an admin added the"
					+ " worker, it keeps the public key of this core, and its last heartbeat came 30 seconds ago or less."
					+ " not-reachable: an admin added the worker, and it is not online.") String state,
			@Schema(description = "The time of the last heartbeat by the clock of core in ISO 8601 and in UTC, for"
					+ " example 2030-01-02T02:00:00Z.") String lastHeartbeatAt) {

		static Worker of(ListedWorker worker) {
			return new Worker(worker.id(), worker.name(), worker.version(), worker.state(),
					worker.lastHeartbeatAt().toString());
		}

	}

	@Schema(name = "WorkerListBroker", description = "The connection of this core instance to RabbitMQ.")
	record Broker(
			@Schema(description = "connected, or the cause without a connection: not-set when the settings have no"
					+ " broker.host, not-reachable, login-refused for a refused username, password, virtual host or"
					+ " permission, or certificate-refused when the certificate of RabbitMQ is not trusted, is expired or"
					+ " is for another host name.") String state,
			@JsonInclude(JsonInclude.Include.NON_NULL) @Schema(description = "without-tls when the broker settings have a"
					+ " broker and the connection has no TLS. Missing without a warning.") @Nullable String warning) {

		static Broker of(BrokerStatus status) {
			return new Broker(status.state(), status.warning());
		}

	}

}
