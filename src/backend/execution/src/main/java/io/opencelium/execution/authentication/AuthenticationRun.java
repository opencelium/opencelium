package io.opencelium.execution.authentication;

import java.util.List;

import org.springframework.stereotype.Component;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.request.RequestBuilder;
import io.opencelium.execution.request.RequestClient;

/**
 * Runs the authentication steps that the request of 1 operation needs, and then that request.
 * <p>
 * An operation needs an authentication step when its request names a step item of that step, directly or through a
 * computed item, and also when the request of a needed step does. Before the first send, the run compares the address
 * of each needed step and of the operation with the accepted addresses of the connector, from the public values alone,
 * and it reads the protected values only after that. It sends the needed steps in the order of the step references,
 * gives the values of their step items to the next requests, and sends the request of the operation last. The first
 * failed step ends the run.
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
	 */
	public RunOutcome run(Operation operation, List<Operation> steps, List<ConfigItem> config,
			ConnectorParts connector) {
		throw new UnsupportedOperationException("The run of the authentication steps is not implemented yet.");
	}

}
