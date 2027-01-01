package io.opencelium.common.transport;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A report can come on a thread of the run, which has no current tenant and must not wait for the database. 2 reports
 * on nodes can come at the same time. At the end of the process, one can also come with or after the end of its run:
 * ignore it. {@code at} is the time of the step, and {@code null} for a step that happens now.
 */
public interface RunReports {

	/**
	 * The signature possibly did not prove the run ID, so it can name another run, also one of another tenant, or no
	 * run. Bytes that name no run give no report.
	 */
	void jobMessageRefused(String run);

	default void runStarted(String run, List<String> nodes) {
		runStarted(run, nodes, null);
	}

	void runStarted(String run, List<String> nodes, @Nullable Instant at);

	default void nodeStarted(String run, String alias, CurrentRounds rounds) {
		nodeStarted(run, alias, rounds, null);
	}

	void nodeStarted(String run, String alias, CurrentRounds rounds, @Nullable Instant at);

	/** Comes after the list of the LOOP is ready. {@code rounds} has only the LOOPs around it. */
	void loopHasRounds(String run, String loop, CurrentRounds rounds, int number);

	/** The last number of {@code rounds} is the round that ended. Only for a round that came to the end of its body. */
	void roundEnded(String run, String loop, CurrentRounds rounds);

	default void nodeEnded(NodeEndReport end) {
		nodeEnded(end, null);
	}

	void nodeEnded(NodeEndReport end, @Nullable Instant at);

	/**
	 * Comes 1 time for each run whose job message the engine could open, also when its flow never started, but not
	 * after an exception of the send, and not for a run that the next process continues. Core keeps the place of the run
	 * until then. An open node can have no report of its end.
	 */
	void runEnded(RunEndReport end);

}
