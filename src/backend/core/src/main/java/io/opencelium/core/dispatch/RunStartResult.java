package io.opencelium.core.dispatch;

import io.opencelium.core.monitoring.RunView;

public sealed interface RunStartResult {

	record Started(RunView run) implements RunStartResult {

	}

	/** Also for no access: the result must not show that the workflow exists. */
	record NotFound() implements RunStartResult {

	}

	record Skipped() implements RunStartResult {

	}

	record QueueFull(String setting, int limit) implements RunStartResult {

	}

}
