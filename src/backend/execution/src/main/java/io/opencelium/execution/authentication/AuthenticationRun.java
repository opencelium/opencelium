package io.opencelium.execution.authentication;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.path.InvokerPath;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;
import io.opencelium.execution.request.RequestOutcome;
import io.opencelium.execution.request.RequestPreparation;
import io.opencelium.execution.request.RequestProxy;
import io.opencelium.execution.request.StepItemValues;

/**
 * Runs the authentication steps that the request of 1 operation needs, and then that request.
 * <p>
 * An operation needs an authentication step when its request names a step item of that step, directly or through a
 * computed item, and also when the request of a needed step does. Before the first send, the run compares the address
 * of each needed step and of the operation with the accepted addresses of the connector, from the public values alone,
 * and it reads no protected value before that. Then it sends the needed steps in the order of the step references,
 * gives the values of their step items to the next requests, and sends the request of the operation last. The first
 * failed step ends the run.
 * <p>
 * Each request reads the protected values at its own build, through the supplier of the connector, after the Request
 * Builder compares the address of that request again. No object of the run keeps a copy of them after the build.
 * <p>
 * The run asks the request client for the paths of the step items that a request of the run names, and for no other
 * path of a step. A request goes through the proxy of the connector, which the run asks for at each send, because the
 * request client zeroes the proxy password after it.
 */
@Component
public final class AuthenticationRun {

	private final RequestBuilder builder;

	private final RequestClient client;

	/**
	 * @param builder builds each request of the run
	 * @param client  sends each request of the run
	 */
	public AuthenticationRun(RequestBuilder builder, RequestClient client) {
		this.builder = builder;
		this.client = client;
	}

	/**
	 * Runs the authentication steps that the operation needs, and then the request of the operation.
	 *
	 * @param operation the operation, with its request and its responses
	 * @param steps     the authentication steps of the invoker, in the order of the invoker
	 * @param config    the items of the config of the invoker, with the access of each item and the text of each
	 *                  private item
	 * @param connector the values, the accepted addresses, the limits and the proxy of the connector
	 * @return each sent request in its order, no address, or the new address of a request; the run sends no request
	 *         when a request has a new address or no address before the first send
	 * @throws IllegalArgumentException when a request needs a value above a limit of the Request Builder; the message
	 *                                  holds no part of a value
	 * @throws IllegalStateException    when a request fails in another way than a failure of the connection, as the
	 *                                  request client says; the message holds no part of a value
	 */
	public RunOutcome run(Operation operation, List<Operation> steps, List<ConfigItem> config,
			ConnectorParts connector) {
		RunPlan plan = RunPlan.of(operation, steps, config);
		Optional<RunOutcome> refused = refusedBeforeTheFirstSend(plan, config, connector);
		if (refused.isPresent()) {
			return refused.get();
		}
		Map<String, String> stepValues = new HashMap<>();
		List<SentRequest> sent = new ArrayList<>();
		for (RunPlan.Planned planned : plan.requests()) {
			Operation current = planned.operation();
			RequestOutcome outcome;
			switch (builder.prepare(current.request(), config, connector.publicValues(), connector.acceptedAddresses(),
					connector.protectedValues(), new StepItemValues(stepValues))) {
				case RequestPreparation.NoAddress _ -> {
					return new RunOutcome.NoAddress();
				}
				case RequestPreparation.NewAddress newAddress -> {
					return new RunOutcome.NewAddress(newAddress.address());
				}
				case RequestPreparation.Prepared prepared ->
					outcome = send(prepared.request(), current, planned.valuePaths(), connector);
			}
			sent.add(new SentRequest(planned.stepId(), outcome.reason(), outcome.statusCode()));
			if (outcome.reason() != null) {
				break;
			}
			planned.itemPaths().forEach((item, path) -> {
				String value = outcome.values().get(path);
				if (value != null) {
					stepValues.put(item, value);
				}
			});
		}
		return new RunOutcome.Sent(sent);
	}

	/**
	 * The result of the comparison of the address of each request of the run with the accepted addresses, from the
	 * public values alone, in the order of the run.
	 *
	 * @return no address or the new address of the first request that does not have an accepted address; empty when
	 *         each request has one
	 */
	private static Optional<RunOutcome> refusedBeforeTheFirstSend(RunPlan plan, List<ConfigItem> config,
			ConnectorParts connector) {
		for (RunPlan.Planned planned : plan.requests()) {
			Optional<RequestAddress> address = RequestAddress.of(planned.operation().request().url(), config,
					connector.publicValues());
			if (address.isEmpty()) {
				return Optional.of(new RunOutcome.NoAddress());
			}
			if (!connector.acceptedAddresses().contains(address.get().text())) {
				return Optional.of(new RunOutcome.NewAddress(address.get()));
			}
		}
		return Optional.empty();
	}

	/** Sends the request through the proxy of the connector when it has one; the proxy is new for each request. */
	private RequestOutcome send(PreparedRequest request, Operation operation, List<InvokerPath> valuePaths,
			ConnectorParts connector) {
		Optional<RequestProxy> proxy = connector.proxy().get();
		return proxy.isPresent()
				? client.send(request, connector.limits(), operation.responses(), proxy.get(), valuePaths)
				: client.send(request, connector.limits(), operation.responses(), valuePaths);
	}

}
