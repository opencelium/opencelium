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
 * items at each send, and the value of the page of a list.
 */
final class NodePreparation {

	/** A {@code request} node has no connector that gives a time limit. */
	private static final Duration TIME_LIMIT = Duration.ofSeconds(30);

	private final NodeInput input;

	private final FixedFields fields;

	private final NodeErrors errors;

	private final NodeTexts texts;

	private NodePreparation(NodeInput input) {
		this.input = input;
		FixedFields ofTheNode = new FixedFields(input);
		this.fields = ofTheNode.pageTarget().map(target -> target.completed(ofTheNode)).orElse(ofTheNode);
		this.errors = new NodeErrors(input.alias(), input.path());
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
		Optional<String> method = NodeRequestWriter.method(fields, errors);
		Optional<PreparedRequest> request = new NodeRequestWriter(fields, texts, errors).request(method,
				NodeUrl.ofRequestNode(fields, errors));
		if (request.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		return new PreparedRequestNode(input.alias(), input.path(), request.get(),
				new RequestLimits(TIME_LIMIT, true, input.limits().maxResponseBytes()));
	}

	private NodePreparationResult operationNode() {
		NodeConnector connector = input.connector();
		Optional<FixedFields> later = fields.pagination().flatMap(pagination -> pagination.ofALaterRequest(fields));
		// The later request has each value of the first one, so it names each item that a request of the node needs.
		Set<String> itemNames = later.orElse(fields).itemNames();
		StepAddresses
			.firstRefused(itemNames, connector.authentication(), connector.config(), connector.publicValues(),
					connector.acceptedAddresses())
			.ifPresent(step -> errors.stepThatCannotGoOut(step.stepId(), step.reason()));
		Optional<String> method = NodeRequestWriter.method(fields, errors);
		Optional<RequestAddress> address = NodeUrl.addressOf(fields, connector, errors);
		// There is no request before a send, so the next calls only find the errors of the other fields.
		fields.pagination().ifPresent(pagination -> pagination.startIn(fields, texts, errors));
		// The later request comes first. The first one can add only an error of the body, which is the last field.
		later.ifPresent(ofALaterPage -> new NodeRequestWriter(ofALaterPage, texts, errors).request(method,
				Optional.empty()));
		new NodeRequestWriter(fields, texts, errors).request(method, Optional.empty());
		if (address.isEmpty() || !errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		return new PreparedOperationNode(input.alias(), input.path(), fields, itemNames, address.get(), connector,
				input.limits(), input.maxPages());
	}

}
