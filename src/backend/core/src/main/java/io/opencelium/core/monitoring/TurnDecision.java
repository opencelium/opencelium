package io.opencelium.core.monitoring;

import java.util.Objects;
import java.util.Optional;

/** What the database decided about the turn of a waiting run. */
public sealed interface TurnDecision {

	/** @param run the result of {@link RunService#giveTurn} */
	static TurnDecision of(Optional<RunAtItsTurn> run) {
		return run.<TurnDecision>map(Given::new).orElseGet(NotWaiting::new);
	}

	/**
	 * The run has its turn.
	 *
	 * @param run the run for the checks and for the job message
	 */
	record Given(RunAtItsTurn run) implements TurnDecision {

		public Given {
			Objects.requireNonNull(run, "run");
		}

	}

	/** Another run has the reservation of the workflow. The run waits as before, and it can get its turn later. */
	record WorkflowReserved() implements TurnDecision {

	}

	/** The tenant has as many open runs as it can have. The run waits as before, and it can get its turn later. */
	record TenantAtItsLimit() implements TurnDecision {

	}

	/** The run waits for no turn any more: it had one, or it ended before its turn. */
	record NotWaiting() implements TurnDecision {

	}

}
