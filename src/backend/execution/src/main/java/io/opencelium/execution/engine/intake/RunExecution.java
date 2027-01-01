package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunReports;
import io.opencelium.common.transport.RunStartData;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.data.ExecutionData;
import io.opencelium.execution.data.RunStart;
import io.opencelium.execution.data.WebhookRequest;
import io.opencelium.execution.engine.flow.ConnectorTurns;
import io.opencelium.execution.engine.flow.Flow;
import io.opencelium.execution.engine.flow.FlowEnd;
import io.opencelium.execution.engine.flow.LongestRunTime;
import io.opencelium.execution.engine.flow.NodeExecution;
import io.opencelium.execution.engine.flow.StopSign;
import io.opencelium.execution.engine.limits.ConnectorCounts;
import io.opencelium.execution.engine.shared.InternalErrors;
import io.opencelium.execution.node.ConditionScriptAction;
import io.opencelium.execution.node.IncorrectNode;
import io.opencelium.execution.node.LoopScriptAction;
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
import io.opencelium.execution.secrets.SavedValueCipher;
import io.opencelium.execution.state.SavedState;
import io.opencelium.execution.state.WorkingFile;

@Component
public final class RunExecution {

	private final NodeAction nodes;

	private final EvaluationThreads evaluations;

	private final Calculation calculation;

	private final ConnectorCounts counts;

	private final UsedRunTimes usedRunTimes;

	public RunExecution(NodeAction nodes, EvaluationThreads evaluations, Calculation calculation,
			ConnectorCounts counts, UsedRunTimes usedRunTimes) {
		this.nodes = nodes;
		this.evaluations = evaluations;
		this.calculation = calculation;
		this.counts = counts;
		this.usedRunTimes = usedRunTimes;
	}

	/** With a {@code saved} state, the run continues: its start is reported already. */
	void execute(OpenedJobMessage opened, Optional<ScriptRunner> scripts, StopSign stop, Clock clock, RunReports reports,
			ThreadFactory threads, WorkingFile workingFile, Optional<SavedState> saved) {
		JobMessage message = opened.message();
		List<String> aliases = List.copyOf(message.nodes().keySet());
		boolean started = saved.isPresent();
		FlowEnd end;
		try {
			List<WorkflowNode> workflow = WorkflowNode.allIn(message);
			NodeInputs inputs = new NodeInputs(message);
			JobMessageSecrets secrets = new JobMessageSecrets(message, opened.key());
			RunConnectors connectors = new RunConnectors(message, opened.key(), clock, counts);
			Map<String, ReadyNode> ready = prepare(workflow, inputs, secrets.ofRequestNodes(), connectors);
			Map<String, ReadyScript> readyScripts = scriptNodesOf(workflow, inputs, scripts);
			Map<String, ReadyCondition> conditions = conditionsOf(workflow, inputs, scripts);
			Map<String, ReadyItems> items = itemsOf(workflow, inputs, scripts);
			try (ExecutionData data = new ExecutionData(evaluations, startOf(message, inputs.pathLimits(), workflow,
					referencesOf(ready, readyScripts, conditions, items), elementReferencesOf(ready), secrets))) {
				if (!started && stop.isSet()) {
					end = stop.endBeforeTheFlow(List.of());
				}
				else if (!started && LatestStart.isOver(message, clock)) {
					// 1 more look at this time, because the preparation of a large workflow needs much time.
					end = stop.endBeforeTheFlow(List.of(LatestStart.TOO_LATE));
				}
				else {
					LongestRunTime longestRunTime = new LongestRunTime(clock,
							Duration.ofSeconds(message.settings().maxDurationSeconds()),
							saved.map(SavedState::usedRunTime).orElse(Duration.ZERO));
					stop.stopAfter(longestRunTime);
					SavedValueCipher cipher = new SavedValueCipher(message.run(), opened.key());
					SavedSteps earlier = saved.map(state -> new SavedSteps(message.run(), state, cipher, clock))
						.orElse(null);
					RunSteps steps = new RunSteps(message.run(), reports, workingFile, cipher, data, inputs, ready, stop,
							clock, earlier);
					NodeExecution requestNodes = new RequestNodes(nodes.savingOpenRequestsIn(steps), ready, scripts,
							data, stop.ofTheRequests());
					NodeExecution scriptNodes = new ScriptNodes(readyScripts, data, stop.ofTheRequests());
					RunConditions runConditions = new RunConditions(calculation, inputs.calculationLimits(), conditions,
							data, stop.ofTheRequests());
					Flow flow = new Flow(message.run(),
							(alias, rounds, wait, turn) -> (readyScripts.containsKey(alias)
									? scriptNodes : requestNodes).execute(alias, rounds, wait, turn),
							runConditions,
							new RunLoops(calculation, inputs.calculationLimits(), items, data, stop.ofTheRequests()),
							steps, threads, stop, turnsOf(workflow, connectors));
					if (earlier == null) {
						steps.runStarted(message.run(), aliases);
						started = true;
					}
					else {
						flow.skip(earlier.restore(message.order(),
								workflow.stream().collect(Collectors.toMap(WorkflowNode::alias, Function.identity())),
								reports, data, runConditions, steps));
					}
					Future<?> writes = usedRunTimes.keepWriting(message.run(), longestRunTime, workingFile);
					try {
						end = flow.walk(message.order());
					}
					finally {
						writes.cancel(false);
					}
				}
			}
		}
		catch (RuntimeException | Error defect) {
			ReportedError error = InternalErrors.ofRun(message.run(), defect);
			end = started ? stop.endWithADefect(error) : stop.endBeforeTheFlow(List.of(error));
		}
		// After the close of the execution data: with this report, core gives the place of the run to another run.
		reports.runEnded(new RunEndReport(message.run(), end.state(), end.errors(), end.acceptedErrors(),
				started ? List.of() : aliases));
	}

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
				case SCRIPT, IF, LOOP, PARALLEL -> {
				}
			}
			pauses.letOtherRunsWork();
		}
		return ready;
	}

	private static ConnectorTurns turnsOf(List<WorkflowNode> workflow, RunConnectors connectors) {
		Map<String, String> connectorsByAlias = new HashMap<>();
		for (WorkflowNode node : workflow) {
			if (node.type() == NodeType.OPERATION) {
				connectorsByAlias.put(node.alias(), node.connector());
			}
		}
		return alias -> Optional.ofNullable(connectorsByAlias.get(alias)).map(connectors::nextRequestOf);
	}

	private PreparedNode preparedOf(NodeInput input) {
		return switch (nodes.prepare(input)) {
			case PreparedNode correct -> correct;
			case IncorrectNode _ -> throw notFoundInTheExamination(input.alias());
		};
	}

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
		return new ReadyCondition.OfExpression(preparedOf(text, node.alias()), node.pathOfTheCondition());
	}

	private Map<String, ReadyItems> itemsOf(List<WorkflowNode> workflow, NodeInputs inputs,
			Optional<ScriptRunner> scripts) {
		Map<String, ReadyItems> items = new HashMap<>();
		Optional<LoopScriptAction> action = scripts.map(runner -> new LoopScriptAction(calculation, runner));
		Pauses pauses = new Pauses();
		for (WorkflowNode node : workflow) {
			if (node.type() == NodeType.LOOP) {
				items.put(node.alias(), itemsOf(node, inputs, action));
			}
			pauses.letOtherRunsWork();
		}
		return items;
	}

	private static ReadyItems itemsOf(WorkflowNode node, NodeInputs inputs, Optional<LoopScriptAction> action) {
		if (!(node.items() instanceof String text)) {
			LoopScriptAction ofTheRun = action.orElseThrow(() -> notFoundInTheExamination(node.alias()));
			return new ReadyItems.OfScript(ofTheRun.prepare(inputs.of(node)), ofTheRun, node.concurrency());
		}
		return new ReadyItems.OfExpression(preparedOf(text, node.alias()), node.pathOfTheItems(), node.concurrency());
	}

	private static PreparedExpression preparedOf(String expression, String alias) {
		return switch (PreparedExpression.prepare(expression)) {
			case PreparationResult.Prepared(PreparedExpression prepared) -> prepared;
			case PreparationResult.IncorrectExpression _, PreparationResult.IncorrectReference _ ->
				throw notFoundInTheExamination(alias);
		};
	}

	private static IllegalStateException notFoundInTheExamination(String alias) {
		return new IllegalStateException(
				"The node " + alias + " has a mistake that the examination of the workflow did not find.");
	}

	private static Map<String, List<WorkflowReference>> referencesOf(Map<String, ReadyNode> ready,
			Map<String, ReadyScript> scripts, Map<String, ReadyCondition> conditions, Map<String, ReadyItems> items) {
		Map<String, List<WorkflowReference>> references = new HashMap<>();
		ready.forEach((alias, node) -> references.put(alias, node.prepared().references()));
		scripts.forEach((alias, script) -> references.put(alias, script.prepared().references()));
		conditions.forEach((alias, condition) -> references.put(alias, condition.references()));
		items.forEach((alias, ofTheLoop) -> references.put(alias, ofTheLoop.references()));
		return references;
	}

	private static Map<String, List<WorkflowReference>> elementReferencesOf(Map<String, ReadyNode> ready) {
		Map<String, List<WorkflowReference>> references = new HashMap<>();
		ready.forEach((alias, node) -> references.put(alias, node.prepared().elementReferences()));
		return references;
	}

	private static RunStart startOf(JobMessage message, PathLimits limits, List<WorkflowNode> workflow,
			Map<String, List<WorkflowReference>> references,
			Map<String, List<WorkflowReference>> elementReferences, JobMessageSecrets secrets) {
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
		return new RunStart(limits, message.order(), references, elementReferences,
				Optional.ofNullable(message.startData()).map(RunExecution::webhookRequestOf), globalVariables,
				secrets.globalVariables(), publicValues);
	}

	private static WebhookRequest webhookRequestOf(RunStartData startData) {
		Map<String, Object> query = new LinkedHashMap<>();
		startData.query()
			.forEach((name, values) -> query.put(name, values.size() == 1 ? values.getFirst() : values));
		return new WebhookRequest(query, startData.headers(), startData.body());
	}

}
