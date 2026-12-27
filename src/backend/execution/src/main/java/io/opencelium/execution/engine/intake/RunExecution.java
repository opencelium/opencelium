package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadFactory;

import org.springframework.stereotype.Component;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.RunStart;
import io.opencelium.execution.engine.flow.Flow;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.flow.LongestRunTime;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.node.ConditionScriptAction;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.NodeAction;
import io.opencelium.execution.node.NodeInput;
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.node.PreparedNode;
import io.opencelium.execution.node.ScriptNodeAction;
import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.PreparationResult;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.path.EvaluationThreads;
import io.opencelium.execution.path.PathLimits;
import io.opencelium.execution.path.Pauses;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.script.ScriptRunner;
import io.opencelium.execution.secrets.OpenedJobMessage;

/** Executes the workflow of 1 run after its examination, from the start of its flow to its end. */
@Component
public final class RunExecution {

	private final NodeAction nodes;

	private final EvaluationThreads evaluations;

	private final Calculation calculation;

	/**
	 * @param nodes       prepares, fills and sends each node that sends a request
	 * @param evaluations evaluate the path of each reference to the result of an earlier node
	 * @param calculation calculates each condition of an IF that is an expression, and the expressions in the inputs of
	 *                    each script
	 */
	public RunExecution(NodeAction nodes, EvaluationThreads evaluations, Calculation calculation) {
		this.nodes = nodes;
		this.evaluations = evaluations;
		this.calculation = calculation;
	}

	/**
	 * Executes the run on the current thread and returns after its end. Only the branches of a Parallel execute on other
	 * threads, and the run ends after all of them. It reports the start of the run, the start and the end of each node, and
	 * the end of the run. The execution data of the run and the kept values of its authentication steps end before the report
	 * of the end, also after an error.
	 * <p>
	 * The latest start time is examined directly before the start of the flow, because the work before it needs time in a
	 * large workflow. At this time or later, the run sends nothing and is failed with {@link LatestStart#TOO_LATE}. The time is
	 * no limit for a run whose flow started. The longest run time of the workflow is: it starts with the flow and stops the
	 * run at its end.
	 * <p>
	 * A run that an OpenCelium user or its process stopped before the start of its flow sends nothing and has no start. The
	 * stop is then its reason, also when its latest start time came after the stop. After the start of the flow, the stop
	 * applies as {@link Flow} describes it.
	 * <p>
	 * An exception or a fault of the JVM is an internal error, and the run is failed with it. But a run that an OpenCelium
	 * user stopped before the error is stopped, with this error: before the start of the flow in each case, and after it only
	 * when the stop prevented something.
	 * <p>
	 * A run whose flow did not start has only the report of its end, so this report has the alias of each node.
	 *
	 * @param opened  the data of a run whose workflow has no mistake, with the key of the run, which the caller closes after
	 *                the end of the run
	 * @param scripts the script runner that prepared the scripts of this run; empty when the host application has no script
	 *                engine, and the workflow then has no script
	 * @param stop    the stop sign of the run, which an OpenCelium user and the process can set at each time
	 * @param clock   the clock for the latest start time, for the longest run time and for the lifetime of each kept value
	 * @param reports gets each change of the run
	 * @param threads makes the thread of each branch of a Parallel
	 */
	void execute(OpenedJobMessage opened, Optional<ScriptRunner> scripts, StopSign stop, Clock clock, RunReports reports,
			ThreadFactory threads) {
		JobMessage message = opened.message();
		List<String> aliases = List.copyOf(message.nodes().keySet());
		boolean started = false;
		FlowEnd end;
		try {
			List<WorkflowNode> workflow = WorkflowNode.allIn(message);
			NodeInputs inputs = new NodeInputs(message);
			JobMessageSecrets secrets = new JobMessageSecrets(message, opened.key());
			Map<String, ReadyNode> ready = prepare(workflow, inputs, secrets.ofRequestNodes(),
					new RunConnectors(message, opened.key(), clock));
			Map<String, ReadyScript> readyScripts = scriptNodesOf(workflow, inputs, scripts);
			Map<String, ReadyCondition> conditions = conditionsOf(workflow, inputs, scripts);
			try (ExecutionData data = new ExecutionData(evaluations, startOf(message, inputs.pathLimits(), workflow,
					referencesOf(ready, readyScripts, conditions), secrets))) {
				if (stop.isSet()) {
					end = stop.endBeforeTheFlow(List.of());
				}
				else if (LatestStart.isOver(message, clock)) {
					end = stop.endBeforeTheFlow(List.of(LatestStart.TOO_LATE));
				}
				else {
					stop.stopAfter(new LongestRunTime(clock,
							Duration.ofSeconds(message.settings().maxDurationSeconds())));
					reports.runStarted(message.run(), aliases);
					started = true;
					NodeExecution requestNodes = new RequestNodes(nodes, ready, scripts, data,
							stop.ofTheRequests());
					NodeExecution scriptNodes = new ScriptNodes(readyScripts, data, stop.ofTheRequests());
					end = new Flow(message.run(),
							alias -> (readyScripts.containsKey(alias) ? scriptNodes : requestNodes).execute(alias),
							new RunConditions(calculation, inputs.calculationLimits(), conditions, data,
									stop.ofTheRequests()),
							reports, threads, stop)
						.walk(message.order());
				}
			}
		}
		catch (RuntimeException | Error defect) {
			ReportedError error = InternalErrors.ofRun(message.run(), defect);
			end = started ? stop.endWithADefect(error) : stop.endBeforeTheFlow(List.of(error));
		}
		reports.runEnded(new RunEndReport(message.run(), end.state(), end.errors(), started ? List.of() : aliases));
	}

	/**
	 * Reads each text of each node that sends a request 1 time for all of the run. A large workflow needs much time, so the
	 * work has pauses.
	 *
	 * @param ofRequestNodes the secrets of each {@code request} node
	 * @param connectors     the secrets and the kept values of each {@code operation} node
	 */
	private Map<String, ReadyNode> prepare(List<WorkflowNode> workflow, NodeInputs inputs, NodeSecrets ofRequestNodes,
			RunConnectors connectors) {
		Map<String, ReadyNode> ready = new HashMap<>();
		Pauses pauses = new Pauses();
		for (WorkflowNode node : workflow) {
			switch (node.type()) {
				case OPERATION -> ready.put(node.alias(), new ReadyNode(preparedOf(inputs.of(node)),
						connectors.keptValuesOf(node.connector()), connectors.secretsOf(node.connector()), node.onError()));
				case REQUEST -> ready.put(node.alias(),
						new ReadyNode(preparedOf(inputs.of(node)), null, ofRequestNodes, node.onError()));
				case SCRIPT, IF, PARALLEL -> {
				}
				case LOOP -> throw notFoundInTheExamination(node.alias());
			}
			pauses.letOtherRunsWork();
		}
		return ready;
	}

	private PreparedNode preparedOf(NodeInput input) {
		return switch (nodes.prepare(input)) {
			case PreparedNode correct -> correct;
			case IncorrectNode _ -> throw notFoundInTheExamination(input.alias());
		};
	}

	/** Reads the inputs of each script node 1 time for all of the run, with pauses as for the other nodes. */
	private Map<String, ReadyScript> scriptNodesOf(List<WorkflowNode> workflow, NodeInputs inputs,
			Optional<ScriptRunner> scripts) {
		Map<String, ReadyScript> ready = new HashMap<>();
		Optional<ScriptNodeAction> action = scripts.map(runner -> new ScriptNodeAction(calculation, runner));
		Pauses pauses = new Pauses();
		for (WorkflowNode node : workflow) {
			if (node.type() == NodeType.SCRIPT) {
				ScriptNodeAction ofTheRun = action.orElseThrow(() -> notFoundInTheExamination(node.alias()));
				ready.put(node.alias(), new ReadyScript(ofTheRun.prepare(inputs.of(node)), ofTheRun));
			}
			pauses.letOtherRunsWork();
		}
		return ready;
	}

	/** Reads the condition of each IF 1 time for all of the run, with pauses as for the other nodes. */
	private Map<String, ReadyCondition> conditionsOf(List<WorkflowNode> workflow, NodeInputs inputs,
			Optional<ScriptRunner> scripts) {
		Map<String, ReadyCondition> conditions = new HashMap<>();
		Optional<ConditionScriptAction> action = scripts.map(runner -> new ConditionScriptAction(calculation, runner));
		Pauses pauses = new Pauses();
		for (WorkflowNode node : workflow) {
			if (node.type() == NodeType.IF) {
				conditions.put(node.alias(), conditionOf(node, inputs, action));
			}
			pauses.letOtherRunsWork();
		}
		return conditions;
	}

	private static ReadyCondition conditionOf(WorkflowNode node, NodeInputs inputs,
			Optional<ConditionScriptAction> action) {
		if (!(node.condition() instanceof String text)) {
			ConditionScriptAction ofTheRun = action.orElseThrow(() -> notFoundInTheExamination(node.alias()));
			return new ReadyCondition.OfScript(ofTheRun.prepare(inputs.of(node)), ofTheRun);
		}
		return switch (PreparedExpression.prepare(text)) {
			case PreparationResult.Prepared(PreparedExpression expression) ->
				new ReadyCondition.OfExpression(expression, node.pathOfTheCondition());
			case PreparationResult.IncorrectExpression _, PreparationResult.IncorrectReference _ ->
				throw notFoundInTheExamination(node.alias());
		};
	}

	private static IllegalStateException notFoundInTheExamination(String alias) {
		return new IllegalStateException(
				"The node " + alias + " has a mistake that the examination of the workflow did not find.");
	}

	/** @return the references of each node that reads a value of the run, by its alias */
	private static Map<String, List<WorkflowReference>> referencesOf(Map<String, ReadyNode> ready,
			Map<String, ReadyScript> scripts, Map<String, ReadyCondition> conditions) {
		Map<String, List<WorkflowReference>> references = new HashMap<>();
		ready.forEach((alias, node) -> references.put(alias, node.prepared().references()));
		scripts.forEach((alias, script) -> references.put(alias, script.prepared().references()));
		conditions.forEach((alias, condition) -> references.put(alias, condition.references()));
		return references;
	}

	/** No webhook starts a run yet, so the run has no start data. */
	private static RunStart startOf(JobMessage message, PathLimits limits, List<WorkflowNode> workflow,
			Map<String, List<WorkflowReference>> references, JobMessageSecrets secrets) {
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
