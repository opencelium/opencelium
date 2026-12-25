package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.CalculationLimits;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.request.PreparedRequest;

/**
 * Gives a prepared node the values of 1 execution, or finds each incorrect field. The fields take the same examination
 * as in the preparation, but here a value of the run has its value.
 */
final class NodeFill {

	private final NodeFields fields;

	private final NodeErrors errors;

	private final NodeTexts texts;

	private NodeFill(PreparedNode node, NodeFields fields, CalculationLimits limits, List<Integer> round,
			RunValues values, Calculation calculation) {
		this.fields = fields;
		this.errors = new NodeErrors(node.alias(), node.path(), round);
		this.texts = NodeTexts.ofAFill(fields.placeholders(), new RunFill(node.alias(), values, calculation, limits),
				errors);
	}

	/**
	 * @return the node for its send, or its errors
	 * @throws java.util.concurrent.CancellationException as {@link NodeAction#fill} describes it
	 * @throws IllegalStateException                      as {@link NodeAction#fill} describes it
	 */
	static NodeFillResult of(PreparedNode node, List<Integer> round, RunValues values, Calculation calculation) {
		return switch (node) {
			case PreparedRequestNode fixed -> new FilledRequestNode(fixed.alias(), fixed.path(), round, fixed.request(),
					fixed.filledRequest(), fixed.limits());
			case OpenRequestNode open ->
				new NodeFill(open, open.fields(), open.calculationLimits(), round, values, calculation)
					.requestNode(open, round);
			case PreparedOperationNode operation ->
				new NodeFill(operation, operation.fields(), operation.calculationLimits(), round, values, calculation)
					.operationNode(operation, round);
		};
	}

	private NodeFillResult requestNode(OpenRequestNode node, List<Integer> round) {
		Optional<PreparedRequest> request = NodeRequestWriter.ofRequestNode(fields, texts, errors);
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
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
