package io.opencelium.execution.node;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestLimits;

final class NodePreparation {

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

	static NodePreparationResult of(NodeInput input) {
		NodePreparation preparation = new NodePreparation(input);
		return preparation.fields.areOfAnOperation() ? preparation.operationNode() : preparation.requestNode();
	}

	private NodePreparationResult requestNode() {
		Optional<PreparedRequest> request = NodeRequestWriter.ofRequestNode(fields, texts, errors);
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		boolean hasOwnTimeLimit = input.timeLimit() != null;
		RequestLimits limits = new RequestLimits(hasOwnTimeLimit ? input.timeLimit() : TIME_LIMIT, true,
				input.limits().maxResponseBytes());
		// An open field without an effect, for example a media type without a body, also needs its examination at the
		// fill.
		return fields.areOpen()
				? new OpenRequestNode(input.alias(), input.path(), fields, limits, hasOwnTimeLimit, input.retry(),
						input.calculationLimits())
				: new PreparedRequestNode(input.alias(), input.path(), request.orElseThrow(), fields.filledRequest(texts),
						limits, hasOwnTimeLimit, input.retry());
	}

	private NodePreparationResult operationNode() {
		OperationExamination.of(fields, input.connector(), texts, errors);
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		return new PreparedOperationNode(input.alias(), input.path(), fields, input.connector(), input.limits(),
				input.calculationLimits(), input.maxPages(), input.timeLimit(), input.retry());
	}

}
