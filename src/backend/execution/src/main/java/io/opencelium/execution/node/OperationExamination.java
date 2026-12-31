package io.opencelium.execution.node;

import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.execution.authentication.StepAddresses;
import io.opencelium.execution.request.RequestAddress;

record OperationExamination(NodeFields fields, Set<String> itemNames, Optional<RequestAddress> address) {

	/**
	 * {@code elementForm} is the description of 1 element of a divided list when the fields do not have it, and else
	 * {@code null}: its placeholders go out too.
	 */
	static OperationExamination of(NodeFields ofTheNode, @Nullable Object elementForm, NodeConnector connector,
			NodeTexts texts, NodeErrors errors) {
		NodeFields fields = ofTheNode.pageTarget()
			.map(target -> target.completed(target.opened(ofTheNode, texts.withoutErrors())))
			.orElse(ofTheNode);
		Optional<NodeFields> later = fields.pagination().flatMap(pagination -> pagination.ofALaterRequest(fields));
		// The later request has each value of the first one, so it names each item that a request of the node needs.
		Set<String> itemNames = new LinkedHashSet<>(later.orElse(fields).itemNames());
		itemNames.addAll(fields.placeholders().namesIn(elementForm));
		StepAddresses.firstRefused(itemNames, connector.shared())
			.ifPresent(step -> errors.stepThatCannotGoOut(step.stepId(), step.reason()));
		Optional<String> method = NodeRequestWriter.method(fields, errors);
		NodeFields withTheUrl = NodeUrl.filled(fields, texts);
		Optional<RequestAddress> address = NodeUrl.addressOf(withTheUrl, connector, errors);
		// The next calls only find errors, because there is no request before a send. The later request comes before
		// the first one, which can add only an error of the body, the last field.
		fields.pagination().ifPresent(pagination -> pagination.startIn(fields, texts, errors));
		later.ifPresent(ofALaterPage -> new NodeRequestWriter(ofALaterPage, texts, errors).request(method,
				Optional.empty()));
		new NodeRequestWriter(fields, texts, errors).request(method, Optional.empty());
		return new OperationExamination(withTheUrl, itemNames, address);
	}

}
