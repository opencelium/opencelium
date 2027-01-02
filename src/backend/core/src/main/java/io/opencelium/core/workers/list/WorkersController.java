package io.opencelium.core.workers.list;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.jspecify.annotations.Nullable;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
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

	private final BrokerConnectionService broker;

	private final WorkerService workers;

	WorkersController(BrokerConnectionService broker, WorkerService workers) {
		this.broker = broker;
		this.workers = workers;
	}

	@GetMapping(PATH)
	@Operation(summary = "Read the worker list",
			description = "Gives the workers that send a heartbeat, and the state of the connection to RabbitMQ of the core"
					+ " instance that gets the request. Each core instance gives the same workers. A new worker leaves the"
					+ " list 24 hours after its last heartbeat, and the list takes 100 new workers or less. Core connects"
					+ " with the broker settings, and tries again until it has a connection. A sender that the"
					+ " database does not hold any more, for example because the OpenCelium user was deleted after its"
					+ " login, gets the answer to a request without a valid token.")
	@ApiResponse(responseCode = "200", description = "The worker list.",
			content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
					schema = @Schema(implementation = WorkerList.class)))
	WorkerList list() {
		return new WorkerList(Broker.of(broker.status()), workers.list().stream().map(Worker::of).toList());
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
			@Schema(description = "new: the worker sends its heartbeat, and no admin added it.") String state,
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
