package io.opencelium.core.monitoring;

import java.util.Objects;
import java.util.Optional;

public sealed interface TurnDecision {

	static TurnDecision of(Optional<RunAtItsTurn> run) {
		return run.<TurnDecision>map(Given::new).orElseGet(NotWaiting::new);
	}

	record Given(RunAtItsTurn run) implements TurnDecision {

		public Given {
			Objects.requireNonNull(run, "run");
		}

	}

	record WorkflowReserved() implements TurnDecision {

	}

	record TenantAtItsLimit() implements TurnDecision {

	}

	record NotWaiting() implements TurnDecision {

	}

}
