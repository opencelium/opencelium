package io.opencelium.core.dispatch;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Service;

import io.opencelium.common.invoker.Operation;
import io.opencelium.common.transport.ConnectorData;
import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.core.connector.runs.RunConnector;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.secrets.run.JobMessageSeal;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.tenant.CurrentTenant;
import io.opencelium.core.workflow.ConnectorUse;
import io.opencelium.core.workflow.WorkflowForStart;

/**
 * Makes the job message of a run: it gathers the data that the engine needs, and the seal of the secrets feature makes the
 * bytes for the transport from them. It reads the limits of the run from the installation settings at each call, so a
 * change of a limit applies only to later runs.
 */
@Service
class RunJobMessages {

	private final CurrentTenant currentTenant;

	private final SettingReader settings;

	private final JobMessageSeal seal;

	RunJobMessages(CurrentTenant currentTenant, SettingReader settings, JobMessageSeal seal) {
		this.currentTenant = currentTenant;
		this.settings = settings;
		this.seal = seal;
	}

	/**
	 * @param run         the run ID
	 * @param workflow    the workflow of the current tenant, which passed the checks before the run
	 * @param connectors  the connector of each node with one, by connector key, as the checks gave them
	 * @param startedBy   who starts the run; the job message has the kind only
	 * @param startBefore the latest start time, exactly as the run record has it
	 * @return the bytes for the transport
	 * @throws io.opencelium.core.secrets.run.JobMessageTooLargeException when the data of the run is above the limit
	 * @throws IllegalStateException                                      when the value of a setting is unreadable
	 */
	byte[] make(String run, WorkflowForStart workflow, Map<String, RunConnector.Usable> connectors,
			StartedBy startedBy, Instant startBefore) {
		Map<String, ConnectorData> data = new HashMap<>();
		connectors.forEach((key, connector) -> data.put(key, connector.data()));
		return seal.seal(new JobMessage(run, currentTenant.get(), startedBy.kind(), startBefore, workflow.nodes(),
				workflow.order(), data, operationsOf(workflow, connectors), workflow.settings(), limits()));
	}

	/** By the alias of the node, because 2 nodes with 1 operation ID can have connectors with different invokers. */
	private static Map<String, Operation> operationsOf(WorkflowForStart workflow,
			Map<String, RunConnector.Usable> connectors) {
		Map<String, Operation> operations = new HashMap<>();
		for (ConnectorUse use : workflow.connectors()) {
			Operation operation = connectors.get(use.connector()).operations().get(use.operation());
			if (operation != null) {
				operations.put(use.alias(), operation);
			}
		}
		return operations;
	}

	private RunLimits limits() {
		return new RunLimits(settings.integer(RunLimitSettings.MAX_RESPONSE_SIZE_MB),
				settings.integer(RunLimitSettings.MAX_PATH_SECONDS),
				settings.integer(RunLimitSettings.MAX_PATH_MEMORY_MB),
				settings.integer(RunLimitSettings.MAX_EXPRESSION_MEMORY_MB),
				settings.integer(RunLimitSettings.MAX_EXPRESSION_SECONDS),
				settings.integer(RunLimitSettings.MAX_PAGES));
	}

}
