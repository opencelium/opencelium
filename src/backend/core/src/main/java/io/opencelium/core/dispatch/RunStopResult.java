package io.opencelium.core.dispatch;

import io.opencelium.core.monitoring.RunView;

public sealed interface RunStopResult {

	record Accepted(RunView run) implements RunStopResult {

	}

	/** Also for no access and for a deleted workflow: the result must not show that the run exists. */
	record NotFound() implements RunStopResult {

	}

	record Ended() implements RunStopResult {

	}

}
