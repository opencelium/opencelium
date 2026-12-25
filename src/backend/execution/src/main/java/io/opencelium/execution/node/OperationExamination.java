package io.opencelium.execution.node;

import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.authentication.StepAddresses;
import io.opencelium.execution.request.RequestAddress;

/**
 * An {@code operation} node after the examination of its fields. The preparation examines the fields with fixed values,
 * and each fill examines all of them. The order of the examination is the order of the errors.
 *
 * @param fields    the fields with the start value of a list. Only a URL that is no longer open has its values in them.
 * @param itemNames the name of each item that a request of the node names
 * @param address   the accepted address of the URL; empty with an error in it, and when only a fill can give the URL
 */
record OperationExamination(NodeFields fields, Set<String> itemNames, Optional<RequestAddress> address) {

	/**
	 * @param ofTheNode the fields of the node, without the start value of the invoker
	 * @param connector the connector of the node
	 * @param texts     gives the values that are known at this time
	 * @param errors    gets the error of each incorrect field
	 */
	static OperationExamination of(NodeFields ofTheNode, NodeConnector connector, NodeTexts texts, NodeErrors errors) {
		NodeFields fields = ofTheNode.pageTarget()
			.map(target -> target.completed(target.opened(ofTheNode, texts.withoutErrors())))
			.orElse(ofTheNode);
		Optional<NodeFields> later = fields.pagination().flatMap(pagination -> pagination.ofALaterRequest(fields));
		// The later request has each value of the first one, so it names each item that a request of the node needs.
		Set<String> itemNames = later.orElse(fields).itemNames();
		StepAddresses
			.firstRefused(itemNames, connector.authentication(), connector.config(), connector.publicValues(),
					connector.acceptedAddresses())
			.ifPresent(step -> errors.stepThatCannotGoOut(step.stepId(), step.reason()));
		Optional<String> method = NodeRequestWriter.method(fields, errors);
		NodeFields withTheUrl = NodeUrl.filled(fields, texts);
		Optional<RequestAddress> address = NodeUrl.addressOf(withTheUrl, connector, errors);
		// There is no request before a send, so the next calls only find the errors of the other fields.
		fields.pagination().ifPresent(pagination -> pagination.startIn(fields, texts, errors));
		// The later request comes first. The first one can add only an error of the body, which is the last field.
		later.ifPresent(ofALaterPage -> new NodeRequestWriter(ofALaterPage, texts, errors).request(method,
				Optional.empty()));
		new NodeRequestWriter(fields, texts, errors).request(method, Optional.empty());
		return new OperationExamination(withTheUrl, itemNames, address);
	}

}
