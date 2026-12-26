package io.opencelium.execution.engine.flow;

import java.time.Duration;
import java.time.InstantSource;

/**
 * The longest run time of 1 run. The time starts with this object, so the engine makes it at the start of the flow: the wait
 * of the run before its flow does not count.
 */
public final class LongestRunTime {

	/**
	 * @param clock   gives the start of the flow, which is the current time of the clock, and each later time
	 * @param longest the longest run time, which the message of the error names
	 */
	public LongestRunTime(InstantSource clock, Duration longest) {
		throw new UnsupportedOperationException("The longest run time has no implementation yet.");
	}

}
