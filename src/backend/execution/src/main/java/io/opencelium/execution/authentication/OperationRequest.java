package io.opencelium.execution.authentication;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestItemNames;
import io.opencelium.execution.request.StepItemValues;

/** The last request of a connector test: an operation of the invoker, built and sent as an authentication step is. */
final class OperationRequest implements LastRequest<Attempt> {

	private final Operation operation;

	private final InvokerRequests requests;

	/**
	 * @param operation the operation, with its request and its responses
	 * @param requests  builds and sends the request
	 */
	OperationRequest(Operation operation, InvokerRequests requests) {
		this.operation = operation;
		this.requests = requests;
	}

	@Override
	public Set<String> itemNames() {
		return RequestItemNames.of(operation.request());
	}

	@Override
	public Optional<RequestAddress> address() {
		return requests.addressOf(operation);
	}

	@Override
	public Result<Attempt> send(StepItemValues stepValues) {
		Attempt attempt = requests.attempt(operation, List.of(), List.of(), stepValues);
		return new Result<>(attempt, switch (attempt) {
			case Attempt.Refused _ -> Answer.NOT_SENT;
			case Attempt.Made made -> Answer.of(made.outcome().reason(), made.outcome().statusCode());
		});
	}

}
