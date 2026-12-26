package io.opencelium.execution.authentication;

import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.SharedConnector;

/**
 * Compares the address of each authentication step that a request needs with the accepted addresses of the connector, from
 * the public values alone. The run of the steps does this before its first send, and the preparation of a node does it 1
 * time for all executions of the node.
 * <p>
 * The texts of the public items in the URLs of all steps of the connector have 1 limit together
 * ({@link SharedConnector#addressOfStep}). The step that goes above it, and each step after it in the invoker, have no
 * address, also in a connector test.
 */
public final class StepAddresses {

	private StepAddresses() {
	}

	/**
	 * @param itemNames the name of each item that the request names
	 * @param connector the items, the authentication steps, the public values and the accepted addresses of the connector
	 * @return the first step in the order of the run that has no address or a new address; empty when the address of each
	 *         needed step is an accepted address
	 */
	public static Optional<RefusedStep> firstRefused(Set<String> itemNames, SharedConnector connector) {
		return firstRefused(RunPlan.of(itemNames, connector, Set.of()), connector);
	}

	/** The first refused step of the plan, as the other operation gives it. */
	static Optional<RefusedStep> firstRefused(RunPlan plan, SharedConnector connector) {
		for (RunPlan.Planned planned : plan.steps()) {
			Optional<Refusal> refusal = refusalOf(connector.addressOfStep(planned.stepId()),
					connector.acceptedAddresses());
			if (refusal.isPresent()) {
				return Optional.of(new RefusedStep(planned.stepId(), refusal.get()));
			}
		}
		return Optional.empty();
	}

	/** @return why a request with this address cannot go out; empty for an accepted address */
	static Optional<Refusal> refusalOf(Optional<RequestAddress> address, Set<String> acceptedAddresses) {
		if (address.isEmpty()) {
			return Optional.of(new RunOutcome.NoAddress());
		}
		return acceptedAddresses.contains(address.get().text()) ? Optional.empty()
				: Optional.of(new RunOutcome.NewAddress(address.get()));
	}

	/**
	 * An authentication step that cannot go out.
	 *
	 * @param stepId the ID of the step
	 * @param reason the reason
	 */
	public record RefusedStep(String stepId, Refusal reason) {

	}

}
