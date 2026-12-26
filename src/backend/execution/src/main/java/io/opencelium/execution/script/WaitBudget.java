package io.opencelium.execution.script;

import java.time.Duration;

/**
 * The time that a caller can wait for the memory and for a free thread of the script engine. Only 1 thread uses a budget.
 * <p>
 * A request that saves a workflow makes 1 budget for all its scripts together, so many short waits have the same limit as 1
 * long wait. A run makes a budget for each code, and each of them ends at the latest start time of the run.
 */
public final class WaitBudget {

	private Duration remaining;

	/** @param limit the longest wait of the caller */
	public WaitBudget(Duration limit) {
		this.remaining = limit;
	}

	/**
	 * @return a budget for a caller that waits as long as the script engine needs. It has the longest time that the script
	 *         engine can count in nanoseconds, approximately 292 years.
	 */
	public static WaitBudget withoutALimit() {
		return new WaitBudget(Duration.ofNanos(Long.MAX_VALUE));
	}

	/** @return the time that the caller can still wait; zero when it waited as long as the limit or longer */
	public Duration remaining() {
		return remaining;
	}

	/** @param waited the time that the caller waited for the memory or for a free thread */
	public void take(Duration waited) {
		remaining = waited.compareTo(remaining) < 0 ? remaining.minus(waited) : Duration.ZERO;
	}

}
