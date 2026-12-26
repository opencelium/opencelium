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

/**
 * Builds and sends the requests of 1 invoker for 1 connector: each authentication step, and the operation of a connector
 * test. Each request reads the protected values at its own build and the proxy at its own send. The object keeps no copy of
 * them.
 */
final class InvokerRequests {

	private final RequestBuilder builder;

	private final RequestClient client;

	private final ConnectorParts connector;

	/**
	 * @param builder   builds each request
	 * @param client    sends each request
	 * @param connector the items, the values, the accepted addresses, the limits and the proxy of the connector
	 */
	InvokerRequests(RequestBuilder builder, RequestClient client, ConnectorParts connector) {
		this.builder = builder;
		this.client = client;
		this.connector = connector;
	}

	/** @return the address of the request from the public values alone; empty when it has none */
	Optional<RequestAddress> addressOf(Operation operation) {
		return RequestAddress.of(operation.request().url(), connector.shared());
	}

	/** @return the most characters that the values of all step items have together */
	long maxStepValueCharacters() {
		return connector.limits().held().valueCharacters();
	}

	/**
	 * Builds the request with the step values and sends it 1 time. A request with an incorrect header, with an item above
	 * a limit, or above its largest size does not go out, and the proxy is not read for it.
	 *
	 * @param operation     the authentication step or the operation, with its request and its responses
	 * @param valuePaths    the paths that the response must have a value for
	 * @param optionalPaths the paths that the response can have a value for
	 * @param stepValues    the value of each step item that the request can need
	 */
	Attempt attempt(Operation operation, List<InvokerPath> valuePaths, List<InvokerPath> optionalPaths,
			StepItemValues stepValues) {
		RequestPreparation preparation;
		try {
			preparation = builder.prepare(operation.request(), connector.shared(), connector.protectedValues(), stepValues,
					connector.limits().held());
			if (preparation instanceof RequestPreparation.Prepared prepared) {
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

	/**
	 * The request that went out, as the outcome of a run lists it, with its operation and its duration. Only a failed
	 * request gets facts: a successful one has no message, and the run keeps each request until its end.
	 *
	 * @param stepId     the ID of the authentication step; {@code null} for the operation of a connector test
	 * @param valuePaths the paths that the response must have a value for
	 */
	SentRequest sentOf(String stepId, Operation operation, List<InvokerPath> valuePaths, Attempt.Made made) {
		RequestOutcome outcome = made.outcome();
		RequestFacts facts = outcome.reason() == null ? RequestFacts.NONE : factsOf(operation, valuePaths, outcome);
		return new SentRequest(stepId, operation.id(), operation.name(), false, outcome.reason(), outcome.statusCode(),
				made.durationMs(), facts);
	}

	private RequestFacts factsOf(Operation operation, List<InvokerPath> valuePaths, RequestOutcome failed) {
		String host = addressOf(operation).map(RequestAddress::host).orElse(null);
		return RequestFactsReader.of(operation, valuePaths, failed, connector.shared(), host);
	}

	/**
	 * The request that did not go out because a value makes it incorrect, as the outcome of a run lists it: a failed
	 * request without a status code and a duration.
	 *
	 * @param stepId the ID of the authentication step; {@code null} for the operation of a connector test
	 */
	SentRequest incorrectOf(String stepId, Operation operation) {
		return sentOf(stepId, operation, List.of(),
				new Attempt.Made(new RequestOutcome(RequestOutcome.Reason.INCORRECT_VALUE, null), null));
	}

	/**
	 * Sends the request through the proxy of the connector when it has one; the proxy is new for each request. The
	 * duration is the time of the send call, from the call to the outcome, so it also holds the evaluation of the error
	 * conditions that follows the full response; the proxy of the connector is not part of it.
	 */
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

	/**
	 * @return {@code true} when the full response came: the response of a status code outside {@code 2XX} counts when
	 *         its status line came, and the response of a {@code 2XX} status code counts when its body came in the time
	 *         limit and within the size limit. A failed connection, TLS or proxy, a time limit and a body above the
	 *         size limit give {@code false}.
	 */
	private static boolean gotAFullResponse(RequestOutcome outcome) {
		RequestOutcome.Reason reason = outcome.reason();
		return reason == null || switch (reason) {
			case STATUS_CODE, ERROR_CONDITION, NO_VALUE -> true;
			case INCORRECT_VALUE, PROXY, NO_CONNECTION, TLS, TIMEOUT, TOO_LARGE -> false;
		};
	}

}
