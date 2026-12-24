package io.opencelium.execution.authentication;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.execution.request.RequestAddress;

/**
 * Compares the address of each authentication step that a request needs with the accepted addresses of the connector, from
 * the public values alone. The run of the steps does this before its first send, and the preparation of a node does it 1
 * time for all executions of the node.
 */
public final class StepAddresses {

	private StepAddresses() {
	}

	/**
	 * @param itemNames         the name of each item that the request names
	 * @param steps             the authentication steps of the invoker, in the order of the invoker
	 * @param config            the items of the config of the invoker
	 * @param publicValues      the text of each public item of the connector, by item name
	 * @param acceptedAddresses the accepted addresses of the connector, each as {@code scheme://host:port}
	 * @return the first step in the order of the run that has no address or a new address; empty when the address of each
	 *         needed step is an accepted address
	 */
	public static Optional<RefusedStep> firstRefused(Set<String> itemNames, List<Operation> steps,
			List<ConfigItem> config, Map<String, String> publicValues, Set<String> acceptedAddresses) {
		return firstRefused(RunPlan.of(itemNames, steps, config, Set.of()), config, publicValues, acceptedAddresses);
	}

	/** The first refused step of the plan, as the other operation gives it. */
	static Optional<RefusedStep> firstRefused(RunPlan plan, List<ConfigItem> config, Map<String, String> publicValues,
			Set<String> acceptedAddresses) {
		for (RunPlan.Planned planned : plan.steps()) {
			Optional<Refusal> refusal = refusalOf(
					RequestAddress.of(planned.step().request().url(), config, publicValues), acceptedAddresses);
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
