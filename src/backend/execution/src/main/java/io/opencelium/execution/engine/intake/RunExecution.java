package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.RunStart;
import io.opencelium.execution.engine.flow.Flow;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.node.PreparedNode;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.secrets.OpenedJobMessage;

/** Executes the workflow of 1 run after its examination, from the start of its flow to its end. */
@Component
public final class RunExecution {

	private final NodeAction nodes;

	private final EvaluationThreads evaluations;

	/**
	 * @param nodes       prepares, fills and sends each node that sends a request
	 * @param evaluations evaluate the path of each reference to the result of an earlier node
	 */
	public RunExecution(NodeAction nodes, EvaluationThreads evaluations) {
		this.nodes = nodes;
		this.evaluations = evaluations;
	}

	/**
	 * @param nodes       prepares, fills and sends each node that sends a request
	 * @param evaluations evaluate the path of each reference to the result of an earlier node
	 * @param calculation calculates the condition of each IF
	 */
	@Autowired
	public RunExecution(NodeAction nodes, EvaluationThreads evaluations, Calculation calculation) {
		this(nodes, evaluations);
	}

	/**
	 * Executes the run on the current thread and returns after its end. It reports the start of the run, the start and the
	 * end of each node, and the end of the run. The execution data of the run and the kept values of its authentication steps
	 * end before the report of the end, also after an error.
	 * <p>
	 * This version of the engine executes only {@code request} nodes and {@code operation} nodes. A run that needs more, at
	 * any place of its workflow, sends nothing and gets no report, so it waits until its latest start time.
	 * <p>
	 * The latest start time is examined directly before the start of the flow, because the work before it needs time in a
	 * large workflow. At this time or later, the run sends nothing and gets no report: core knows the time itself, and it
	 * shows the run as failed since then. The time is no limit for a run whose flow started.
	 * <p>
	 * An exception or a fault of the JVM outside a node is an internal error, and the run is failed with it. Before the
	 * start of the flow, the report of the end is then the only one, so it has the alias of each node.
	 *
	 * @param opened  the data of a run whose workflow has no mistake, with the key of the run, which the caller closes after
	 *                the end of the run
	 * @param clock   the clock for the latest start time and for the lifetime of each kept value
	 * @param reports gets each change of the run
	 */
	void execute(OpenedJobMessage opened, Clock clock, RunReports reports) {
		JobMessage message = opened.message();
		List<String> aliases = List.copyOf(message.nodes().keySet());
		boolean started = false;
		FlowEnd end;
		try {
			List<WorkflowNode> workflow = WorkflowNode.allIn(message);
			if (!workflow.stream().allMatch(RunExecution::isExecutable)) {
				return;
			}
			NodeInputs inputs = new NodeInputs(message);
			JobMessageSecrets secrets = new JobMessageSecrets(message, opened.key());
			Map<String, ReadyNode> ready = prepare(workflow, inputs, secrets.ofRequestNodes(),
					new RunConnectors(message, opened.key(), clock));
			try (ExecutionData data = new ExecutionData(evaluations,
					startOf(message, inputs.pathLimits(), workflow, ready, secrets))) {
				if (!clock.instant().isBefore(message.startBefore())) {
					return;
				}
				reports.runStarted(message.run(), aliases);
				started = true;
				end = new Flow(message.run(), new RequestNodes(nodes, ready, data), reports).walk(message.order());
			}
		}
		catch (RuntimeException | Error defect) {
			end = new FlowEnd(RunEndState.FAILED, List.of(InternalErrors.ofRun(message.run(), defect)));
		}
		reports.runEnded(new RunEndReport(message.run(), end.state(), end.errors(), started ? List.of() : aliases));
	}

	private static boolean isExecutable(WorkflowNode node) {
		return switch (node.type()) {
			case OPERATION, REQUEST -> true;
			case SCRIPT, IF, LOOP, PARALLEL -> false;
		};
	}

	/**
	 * Reads each text of each node 1 time for all of the run. A large workflow needs much time, so the work has pauses.
	 *
	 * @param ofRequestNodes the secrets of each {@code request} node
	 * @param connectors     the secrets and the kept values of each {@code operation} node
	 */
	private Map<String, ReadyNode> prepare(List<WorkflowNode> workflow, NodeInputs inputs, NodeSecrets ofRequestNodes,
			RunConnectors connectors) {
		Map<String, ReadyNode> ready = new HashMap<>();
		Pauses pauses = new Pauses();
		for (WorkflowNode node : workflow) {
			PreparedNode prepared = switch (nodes.prepare(inputs.of(node))) {
				case PreparedNode correct -> correct;
				case IncorrectNode _ -> throw new IllegalStateException(
						"The node " + node.alias() + " has a mistake that the examination of the workflow did not find.");
			};
			ready.put(node.alias(), node.type() == NodeType.OPERATION
					? new ReadyNode(prepared, connectors.keptValuesOf(node.connector()),
							connectors.secretsOf(node.connector()))
					: new ReadyNode(prepared, null, ofRequestNodes));
			pauses.letOtherRunsWork();
		}
		return ready;
	}

	/** No webhook starts a run yet, so the run has no start data. */
	private static RunStart startOf(JobMessage message, PathLimits limits, List<WorkflowNode> workflow,
			Map<String, ReadyNode> ready, JobMessageSecrets secrets) {
		Map<String, List<WorkflowReference>> references = new HashMap<>();
		ready.forEach((alias, node) -> references.put(alias, node.prepared().references()));
		Map<String, Object> globalVariables = new HashMap<>();
		message.globalVariables().forEach((name, variable) -> {
			if (variable.secret() == null) {
				globalVariables.put(name, variable.value());
			}
		});
		Map<String, Map<String, String>> publicValues = new HashMap<>();
		for (WorkflowNode node : workflow) {
			if (node.type() == NodeType.OPERATION) {
				publicValues.put(node.alias(), message.connectors().get(node.connector()).publicValues());
			}
		}
		return new RunStart(limits, message.order(), references, Optional.empty(), globalVariables,
				secrets.globalVariables(), publicValues);
	}

}
