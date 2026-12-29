package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunLimits;
import io.opencelium.execution.authentication.RunStop;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.script.RunScriptEngine;
import io.opencelium.execution.script.ScriptLimits;
import io.opencelium.execution.script.ScriptRunner;

@Component
public final class RunPreparation {

	private final NodeAction nodes;

	private final Optional<RunScriptEngine> scriptEngine;

	public RunPreparation(NodeAction nodes, Optional<RunScriptEngine> scriptEngine) {
		this.nodes = nodes;
		this.scriptEngine = scriptEngine;
	}

	Optional<ScriptRunner> scriptsOf(JobMessage message, RunStop stop) {
		RunLimits limits = message.limits();
		// No script runs with this UTC: errorsOf refuses a workflow with a script and an unknown time zone.
		ZoneId timeZone = RunTimeZone.of(message).orElse(ZoneOffset.UTC);
		return scriptEngine.map(engine -> new ScriptRunner(engine,
				new ScriptLimits(limits.maxScriptSeconds(), limits.maxScriptMemoryMb()), timeZone, stop));
	}

	/**
	 * Also examines a node that the run possibly does not reach: a run must not fail in the middle and leave incomplete
	 * data in the external systems. Empty only when the latest start time came before the script engine examined each
	 * code, so the caller must look at this time too.
	 */
	Optional<List<ReportedError>> errorsOf(JobMessage message, Optional<ScriptRunner> scripts, Clock clock) {
		return WorkflowExamination.errorsOf(nodes, scripts, message, clock);
	}

}
