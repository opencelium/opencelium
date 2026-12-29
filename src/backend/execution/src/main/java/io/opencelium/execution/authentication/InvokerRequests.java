package io.opencelium.execution.authentication;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.request.IncorrectRequestException;
import io.opencelium.execution.request.ItemLimitException;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestHeaders;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.RequestPreparation;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.request.RequestSizeException;
import io.opencelium.execution.request.StepItemValues;

final class InvokerRequests {

	private final RequestBuilder builder;

	private final RequestClient client;

	private final ConnectorParts connector;

	InvokerRequests(RequestBuilder builder, RequestClient client, ConnectorParts connector) {
		this.builder = builder;
		this.client = client;
		this.connector = connector;
	}

	Optional<RequestAddress> addressOf(Operation operation) {
		return RequestAddress.of(operation.request().url(), connector.shared());
	}

	long maxStepValueCharacters() {
		return connector.limits().held().valueCharacters();
	}

	Attempt attempt(Operation operation, List<InvokerPath> valuePaths, List<InvokerPath> optionalPaths,
			StepItemValues stepValues) {
		RequestPreparation preparation;
		try {
			preparation = builder.prepare(operation.request(), connector.shared(), connector.protectedValues(), stepValues,
					connector.limits().held());
			if (preparation instanceof RequestPreparation.Prepared prepared) {
				// The request client does this check too, but its exception would end the run without a result.
				RequestHeaders.check(prepared.request());
			}
		}
		catch (ItemLimitException | RequestSizeException | IncorrectRequestException _) {
			return new Attempt.Refused(new Refusal.IncorrectValue());
		}
		return switch (preparation) {
			case RequestPreparation.NoAddress _ -> new Attempt.Refused(new RunOutcome.NoAddress());
			case RequestPreparation.NewAddress newAddress ->
				new Attempt.Refused(new RunOutcome.NewAddress(newAddress.address()));
			case RequestPreparation.Prepared prepared -> send(prepared, operation, valuePaths, optionalPaths);
		};
	}

	SentRequest sentOf(String stepId, Operation operation, List<InvokerPath> valuePaths, Attempt.Made made) {
		RequestOutcome outcome = made.outcome();
		RequestFacts facts = outcome.reason() == null ? RequestFacts.NONE : factsOf(operation, valuePaths, outcome);
		return new SentRequest(stepId, operation.id(), operation.name(), false, outcome.reason(), outcome.statusCode(),
				made.durationMs(), facts);
	}

	private RequestFacts factsOf(Operation operation, List<InvokerPath> valuePaths, RequestOutcome failed) {
		// From the public values alone, because a message shows this host.
		String host = addressOf(operation).map(RequestAddress::host).orElse(null);
		return RequestFactsReader.of(operation, valuePaths, failed, connector.shared(), host);
	}

	SentRequest incorrectOf(String stepId, Operation operation) {
		return sentOf(stepId, operation, List.of(),
				new Attempt.Made(new RequestOutcome(RequestOutcome.Reason.INCORRECT_VALUE, null), null));
	}

	private Attempt.Made send(RequestPreparation.Prepared prepared, Operation operation, List<InvokerPath> valuePaths,
			List<InvokerPath> optionalPaths) {
		Optional<RequestProxy> proxy = connector.proxy().get();
		long start = System.nanoTime();
		RequestOutcome outcome = proxy.isPresent()
				? client.send(prepared.request(), connector.limits(), operation.responses(), proxy.get(), valuePaths,
						optionalPaths)
				: client.send(prepared.request(), connector.limits(), operation.responses(), valuePaths, optionalPaths);
		long elapsed = System.nanoTime() - start;
		return new Attempt.Made(outcome, gotAFullResponse(outcome) ? TimeUnit.NANOSECONDS.toMillis(elapsed) : null);
	}

	private static boolean gotAFullResponse(RequestOutcome outcome) {
		RequestOutcome.Reason reason = outcome.reason();
		return reason == null || switch (reason) {
			case STATUS_CODE, ERROR_CONDITION, NO_VALUE -> true;
			case INCORRECT_VALUE, PROXY, NO_CONNECTION, TLS, TIMEOUT, TOO_LARGE -> false;
		};
	}

}
