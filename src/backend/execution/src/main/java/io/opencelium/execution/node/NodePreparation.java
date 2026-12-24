package io.opencelium.execution.node;

import java.time.Duration;
import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.authentication.StepAddresses;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestLimits;

/**
 * Prepares 1 node for its executions, or finds each of its incorrect fields. {@link FixedFields} first refuses a node with
 * a part that needs a value of the run. The fields are then examined in the order of the errors. The request of a
 * {@code request} node is complete after the preparation. The request of an {@code operation} node gets the values of its
 * items at each send.
 */
final class NodePreparation {

	/** A {@code request} node has no connector that gives a time limit. */
	private static final Duration TIME_LIMIT = Duration.ofSeconds(30);

	private final NodeInput input;

	private final FixedFields fields;

	private final NodeErrors errors;

	private final NodeRequestWriter writer;

	private NodePreparation(NodeInput input) {
		this.input = input;
		this.fields = new FixedFields(input);
		this.errors = new NodeErrors(input.alias(), input.path());
		this.writer = new NodeRequestWriter(fields, NodeTexts.ofAPreparation(fields.placeholders(), errors), errors);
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
		Optional<PreparedRequest> request = writer.request(writer.method(), NodeUrl.ofRequestNode(fields, errors));
		if (request.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		return new PreparedRequestNode(input.alias(), input.path(), request.get(),
				new RequestLimits(TIME_LIMIT, true, input.limits().maxResponseBytes()));
	}

	private NodePreparationResult operationNode() {
		NodeConnector connector = input.connector();
		Set<String> itemNames = fields.itemNames();
		StepAddresses
			.firstRefused(itemNames, connector.authentication(), connector.config(), connector.publicValues(),
					connector.acceptedAddresses())
			.ifPresent(step -> errors.stepThatCannotGoOut(step.stepId(), step.reason()));
		Optional<String> method = writer.method();
		Optional<RequestAddress> address = NodeUrl.addressOf(fields, connector, errors);
		// Without the URL there is no request yet: this call only finds the errors of the other fields.
		writer.request(method, Optional.empty());
		if (address.isEmpty() || !errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		return new PreparedOperationNode(input.alias(), input.path(), fields, itemNames, address.get(), connector,
				input.limits());
	}

}
