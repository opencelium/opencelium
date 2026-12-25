package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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
import io.opencelium.execution.node.PreparedNode;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.reference.WorkflowReference;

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
	 * Executes the run on the current thread and returns after its end. It reports the start of the run, the start and the
	 * end of each node, and the end of the run. The execution data of the run ends before the report of the end, also after
	 * an error.
	 * <p>
	 * This version of the engine executes only {@code request} nodes, and it uses no global variable and no global proxy. A
	 * run that needs more, at any place of its workflow, sends nothing and gets no report, so it waits until its latest start
	 * time. Without the rule for the global proxy, a request would go past the proxy that the tenant admin set.
	 * <p>
	 * The latest start time is examined directly before the start of the flow, because the work before it needs time in a
	 * large workflow. At this time or later, the run sends nothing and gets no report: core knows the time itself, and it
	 * shows the run as failed since then. The time is no limit for a run whose flow started.
	 * <p>
	 * An exception or a fault of the JVM outside a node is an internal error, and the run is failed with it. Before the
	 * start of the flow, the report of the end is then the only one, so it has the alias of each node.
	 *
	 * @param message the data of a run whose workflow has no mistake
	 * @param clock   the clock for the latest start time
	 * @param reports gets each change of the run
	 */
	void execute(JobMessage message, Clock clock, RunReports reports) {
		List<String> aliases = List.copyOf(message.nodes().keySet());
		boolean started = false;
		FlowEnd end;
		try {
			List<WorkflowNode> workflow = WorkflowNode.allIn(message);
			if (message.globalProxy() != null || workflow.stream().anyMatch(node -> node.type() != NodeType.REQUEST)) {
				return;
			}
			NodeInputs inputs = new NodeInputs(message.limits());
			Map<String, PreparedNode> prepared = prepare(workflow, inputs);
			Map<String, List<WorkflowReference>> references = referencesOf(prepared);
			if (readsAGlobalVariable(references)) {
				return;
			}
			try (ExecutionData data = new ExecutionData(evaluations, new RunStart(inputs.pathLimits(), message.order(),
					references, Optional.empty(), Map.of(), Map.of(), Map.of()))) {
				if (!clock.instant().isBefore(message.startBefore())) {
					return;
				}
				reports.runStarted(message.run(), aliases);
				started = true;
				end = new Flow(message.run(), new RequestNodes(nodes, prepared, data), reports).walk(message.order());
			}
		}
		catch (RuntimeException | Error defect) {
			end = new FlowEnd(RunEndState.FAILED, List.of(InternalErrors.ofRun(message.run(), defect)));
		}
		reports.runEnded(new RunEndReport(message.run(), end.state(), end.errors(), started ? List.of() : aliases));
	}

	/** Reads each text of each node 1 time for all of the run. A large workflow needs much time, so the work has pauses. */
	private Map<String, PreparedNode> prepare(List<WorkflowNode> workflow, NodeInputs inputs) {
		Map<String, PreparedNode> prepared = new HashMap<>();
		Pauses pauses = new Pauses();
		for (WorkflowNode node : workflow) {
			prepared.put(node.alias(), switch (nodes.prepare(inputs.ofRequest(node))) {
				case PreparedNode correct -> correct;
				case IncorrectNode _ -> throw new IllegalStateException(
						"The node " + node.alias() + " has a mistake that the examination of the workflow did not find.");
			});
			pauses.letOtherRunsWork();
		}
		return prepared;
	}

	private static Map<String, List<WorkflowReference>> referencesOf(Map<String, PreparedNode> prepared) {
		Map<String, List<WorkflowReference>> references = new HashMap<>();
		prepared.forEach((alias, node) -> references.put(alias, node.references()));
		return references;
	}

	private static boolean readsAGlobalVariable(Map<String, List<WorkflowReference>> references) {
		return references.values()
			.stream()
			.flatMap(List::stream)
			.anyMatch(WorkflowReference.GlobalParam.class::isInstance);
	}

}
