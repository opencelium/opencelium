package io.opencelium.core.dispatch;

public sealed interface ScheduledStartResult {

	record Started() implements ScheduledStartResult {

	}

	/// The time has its run already, from another core instance or from before a crash.
	record Repeated() implements ScheduledStartResult {

	}

	record Skipped() implements ScheduledStartResult {

	}

	record QueueFull() implements ScheduledStartResult {

	}

	record WorkflowNotFound() implements ScheduledStartResult {

	}

}
