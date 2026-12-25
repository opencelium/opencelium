package io.opencelium.execution.node;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

/**
 * Prepares 1 node for its executions, or finds each incorrect field with a fixed value. {@link NodeFields} first
 * refuses a node with a part that the engine cannot read. The fields are then examined in the order of the errors. The
 * request of a {@code request} node without a value of the run is complete after the preparation. For each other node,
 * {@link NodeFill} examines the fields again with the values of each execution.
 */
final class NodePreparation {

	/** A {@code request} node has no connector that gives a time limit. */
	private static final Duration TIME_LIMIT = Duration.ofSeconds(30);

	private final NodeInput input;

	private final NodeFields fields;

	private final NodeErrors errors;

	private final NodeTexts texts;

	private NodePreparation(NodeInput input) {
		this.input = input;
		this.fields = new NodeFields(input);
		this.errors = new NodeErrors(input.alias(), input.path(), List.of());
		this.texts = NodeTexts.ofAPreparation(fields.placeholders(), errors);
	}

	/**
	 * @return the node for each of its executions, or its errors
	 * @throws IllegalArgumentException as {@link NodeAction#prepare} describes it
	 */
	static NodePreparationResult of(NodeInput input) {
		NodePreparation preparation = new NodePreparation(input);
		return preparation.fields.areOfAnOperation() ? preparation.operationNode() : preparation.requestNode();
	}

	private NodePreparationResult requestNode() {
		Optional<PreparedRequest> request = NodeRequestWriter.ofRequestNode(fields, texts, errors);
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		RequestLimits limits = new RequestLimits(TIME_LIMIT, true, input.limits().maxResponseBytes());
		// An open field without an effect, for example a media type without a body, also needs its examination at the fill.
		return fields.areOpen()
				? new OpenRequestNode(input.alias(), input.path(), fields, limits, input.calculationLimits())
				: new PreparedRequestNode(input.alias(), input.path(), request.orElseThrow(), fields.filledRequest(texts),
						limits);
	}

	private NodePreparationResult operationNode() {
		OperationExamination.of(fields, input.connector(), texts, errors);
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		return new PreparedOperationNode(input.alias(), input.path(), fields, input.connector(), input.limits(),
				input.calculationLimits(), input.maxPages());
	}

}
