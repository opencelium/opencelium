package io.opencelium.common.transport;

import java.time.Instant;
import java.util.List;

/**
 * A report can come on a thread of the run, which has no current tenant and must not wait for the database. 2 reports
 * on nodes can come at the same time. At the end of the process, one can also come with or after the end of its run:
 * ignore it.
 */
public interface RunReports {

	/**
	 * The signature possibly did not prove the run ID, so it can name another run, also one of another tenant, or no
	 * run. Bytes that name no run give no report.
	 */
	void jobMessageRefused(String run);

	void runStarted(String run, List<String> nodes);

	default void runStarted(String run, List<String> nodes, Instant at) {
		throw new UnsupportedOperationException();
	}

	void nodeStarted(String run, String alias, CurrentRounds rounds);

	default void nodeStarted(String run, String alias, CurrentRounds rounds, Instant at) {
		throw new UnsupportedOperationException();
	}

	/** Comes after the list of the LOOP is ready. {@code rounds} has only the LOOPs around it. */
	void loopHasRounds(String run, String loop, CurrentRounds rounds, int number);

	/** The last number of {@code rounds} is the round that ended. Only for a round that came to the end of its body. */
	void roundEnded(String run, String loop, CurrentRounds rounds);

	void nodeEnded(NodeEndReport end);

	default void nodeEnded(NodeEndReport end, Instant at) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Comes 1 time for each run whose job message the engine could open, also when its flow never started, but not
	 * after an exception of the send. Core keeps the place of the run until then. An open node can have no report of
	 * its end.
	 */
	void runEnded(RunEndReport end);

}
