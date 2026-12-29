package io.opencelium.execution.authentication;

import java.util.Optional;
import java.util.Set;

import io.opencelium.execution.request.RequestAddress;
import io.opencelium.execution.request.SharedConnector;

public final class StepAddresses {

	private StepAddresses() {
	}

	public static Optional<RefusedStep> firstRefused(Set<String> itemNames, SharedConnector connector) {
		return firstRefused(RunPlan.of(itemNames, connector, Set.of()), connector);
	}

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

	static Optional<Refusal> refusalOf(Optional<RequestAddress> address, Set<String> acceptedAddresses) {
		if (address.isEmpty()) {
			return Optional.of(new RunOutcome.NoAddress());
		}
		return acceptedAddresses.contains(address.get().text()) ? Optional.empty()
				: Optional.of(new RunOutcome.NewAddress(address.get()));
	}

	public record RefusedStep(String stepId, Refusal reason) {

	}

}
