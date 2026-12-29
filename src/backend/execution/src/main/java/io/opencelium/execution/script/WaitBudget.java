package io.opencelium.execution.script;

import java.time.Duration;

/** Only for 1 thread. A save has 1 budget for all its scripts: many short waits have the limit of 1 long wait. */
public final class WaitBudget {

	private Duration remaining;

	public WaitBudget(Duration limit) {
		this.remaining = limit;
	}

	public static WaitBudget withoutALimit() {
		return new WaitBudget(Duration.ofNanos(Long.MAX_VALUE));
	}

	public Duration remaining() {
		return remaining;
	}

	public void take(Duration waited) {
		remaining = waited.compareTo(remaining) < 0 ? remaining.minus(waited) : Duration.ZERO;
	}

}
