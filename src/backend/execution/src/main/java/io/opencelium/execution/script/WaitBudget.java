package io.opencelium.execution.script;

import java.time.Duration;

/**
 * The time that 1 request can wait for a free thread of the script engine, for all its scripts together. A request makes 1
 * budget and gives it to each check, so many short waits have the same limit as 1 long wait. Only 1 thread uses a budget.
 */
public final class WaitBudget {

	/** @param limit the longest wait of the request */
	public WaitBudget(Duration limit) {
		throw new UnsupportedOperationException();
	}

	/** @return the time that the request can still wait; zero when it waited as long as the limit or longer */
	public Duration remaining() {
		throw new UnsupportedOperationException();
	}

	/** @param waited the time that the request waited for a free thread */
	public void take(Duration waited) {
		throw new UnsupportedOperationException();
	}

}
