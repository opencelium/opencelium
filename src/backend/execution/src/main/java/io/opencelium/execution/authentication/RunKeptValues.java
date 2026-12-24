package io.opencelium.execution.authentication;

import java.time.Duration;
import java.time.InstantSource;
import java.util.concurrent.CancellationException;

import io.opencelium.common.connector.KeptValues;

/**
 * The kept values of 1 connector in 1 run: the value of each step item with a lifetime, from the full response of its
 * authentication step to the end of that lifetime. All nodes of the run that have this connector share 1 object, also
 * when they execute at the same time. Another connector and another run have their own object, so they share no value.
 */
public final class RunKeptValues {

	/** @param clock gives the time for the start and for the end of a lifetime */
	public RunKeptValues(InstantSource clock) {
		throw new UnsupportedOperationException("The kept values of a run have no implementation yet.");
	}

	/**
	 * The kept values for 1 execution of a node. The object is for the thread of this execution. It remembers the values
	 * that the execution used, so its {@link KeptValues#end()} ends only these values, and a newer value of another
	 * execution stays.
	 * <p>
	 * 1 send of the authentication steps at a time goes out for the connector. The next execution waits for it, and then it
	 * gets the values that this send kept.
	 * <p>
	 * {@link KeptValues#use} throws a {@link CancellationException} when the thread is interrupted while it waits, or before
	 * the wait. The execution then sends no authentication step, and the interrupt flag of the thread stays set.
	 *
	 * @param longestWait the longest time that the execution waits for the send of another execution: the time limit of the
	 *                    connector. After this time, the execution sends the authentication steps itself.
	 */
	public KeptValues forExecution(Duration longestWait) {
		throw new UnsupportedOperationException("The kept values of a run have no implementation yet.");
	}

}
