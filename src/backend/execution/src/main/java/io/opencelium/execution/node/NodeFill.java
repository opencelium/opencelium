package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.Supplier;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.script.ScriptRunner;

/**
 * Gives a prepared node the values of 1 execution, or finds each incorrect field. The fields take the same examination
 * as in the preparation, but here a value of the run has its value. The headers with a secret global variable get their
 * values in a second fill, which the send starts directly before the request.
 */
final class NodeFill {

	private final NodeFields fields;

	private final RunFill run;

	private final NodeErrors errors;

	private final NodeTexts texts;

	private NodeFill(String alias, String path, List<Integer> round, NodeFields fields, RunFill run) {
		this.fields = fields;
		this.run = run;
		this.errors = new NodeErrors(alias, path, round);
		this.texts = NodeTexts.ofAFill(fields.placeholders(), run, errors);
	}

	/** The fill before the send, which asks for no secret. */
	private static NodeFill beforeTheSend(PreparedNode node, NodeFields fields, CalculationLimits limits,
			List<Integer> round, RunValues values, Calculation calculation, Optional<ScriptRunner> scripts) {
		return new NodeFill(node.alias(), node.path(), round, fields, new RunFill(node.alias(), values, calculation,
				limits, Set.of(), scripts.map(runner -> new FieldScripts(runner, calculation, limits))));
	}

	/**
	 * @param scripts runs the scripts of the run; empty when the engine has no script engine
	 * @return the node for its send, or its errors
	 * @throws CancellationException as {@link NodeAction#fill} describes it
	 * @throws IllegalStateException as {@link NodeAction#fill} describes it
	 */
	static NodeFillResult of(PreparedNode node, List<Integer> round, RunValues values, Calculation calculation,
			Optional<ScriptRunner> scripts) {
		return switch (node) {
			case PreparedRequestNode fixed -> new FilledRequestNode(fixed.alias(), fixed.path(), round, fixed.request(),
					fixed.filledRequest(), fixed.limits());
			case OpenRequestNode open -> {
				NodeFill fill = beforeTheSend(open, open.fields(), open.calculationLimits(), round, values, calculation,
						scripts);
				yield fill.withTheErrorsOfTheScripts(() -> fill.requestNode(open, round, values));
			}
			case PreparedOperationNode operation -> {
				NodeFill fill = beforeTheSend(operation, operation.fields(), operation.calculationLimits(), round, values,
						calculation, scripts);
				yield fill.withTheErrorsOfTheScripts(() -> fill.operationNode(operation, round));
			}
		};
	}

	/**
	 * Does the examination of all fields. When something ends it before the last field, for example the stop of the run, a
	 * script of the node possibly has an error already. The node is then incorrect in each case, so this error must not get
	 * lost.
	 *
	 * @throws CancellationException when something ends the examination, and no script of the node has an error
	 */
	private NodeFillResult withTheErrorsOfTheScripts(Supplier<NodeFillResult> examination) {
		try {
			return examination.get();
		}
		catch (CancellationException ended) {
			List<NodeError> ofTheScripts = run.errorsOfTheScripts();
			if (ofTheScripts.isEmpty()) {
				throw ended;
			}
			errors.addAll(ofTheScripts);
			return new IncorrectNode(errors.list());
		}
	}

	/**
	 * Gives the headers with a secret global variable their values, and examines all fields with them. The caller sends the
	 * request directly after this, and it keeps no plaintext after the request.
	 *
	 * @param node a node that {@link #of} gave, so its URL has an address of each secret
	 * @return the node with its request, or its errors
	 * @throws CancellationException as {@link NodeAction#send} describes it
	 * @throws IllegalStateException as {@link NodeAction#send} describes it
	 */
	static NodeFillResult withTheSecrets(SecretRequestNode node, Calculation calculation) {
		NodeFields fields = node.fields();
		RunFill run = new RunFill(node.alias(), node.values(), calculation, node.calculationLimits(),
				fields.secretVariables().keySet());
		NodeFill fill = new NodeFill(node.alias(), node.path(), node.round(), fields, run);
		Optional<PreparedRequest> request = NodeRequestWriter.ofRequestNode(fields, fill.texts, fill.errors);
		if (!fill.errors.isEmpty()) {
			return new IncorrectNode(fill.errors.list());
		}
		return new FilledRequestNode(node.alias(), node.path(), node.round(), request.orElseThrow(),
				node.filledRequest(), node.limits());
	}

	private NodeFillResult requestNode(OpenRequestNode node, List<Integer> round, RunValues values) {
		Optional<PreparedRequest> request = NodeRequestWriter.ofRequestNode(fields, texts, errors);
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		if (!fields.secretVariables().isEmpty()) {
			NodeFields filled = NodeUrl.filled(fields, texts).filledWith(texts);
			return new SecretRequestNode(node.alias(), node.path(), round, filled, filled.filledRequest(texts),
					node.limits(), values, node.calculationLimits());
		}
		return new FilledRequestNode(node.alias(), node.path(), round, request.orElseThrow(), filledRequest(),
				node.limits());
	}

	private NodeFillResult operationNode(PreparedOperationNode node, List<Integer> round) {
		OperationExamination examination = OperationExamination.of(fields, node.connector(), texts, errors);
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		return new FilledOperationNode(node.alias(), node.path(), round, examination.fields().filledWith(texts),
				examination.itemNames(), examination.address().orElseThrow(), filledRequest(), node.connector(),
				node.limits(), node.maxPages());
	}

	/** The later nodes read the values of the workflow, without the start value of the invoker. */
	private FilledRequest filledRequest() {
		return fields.filledWith(texts).filledRequest(texts);
	}

}
