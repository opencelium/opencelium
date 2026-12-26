package io.opencelium.core.dispatch.watch;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.ThreadFactory;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.tenant.TenantRunner;

/**
 * Writes the last states of the runs of this process before its end. The write tries again until the run records have each
 * end, because no later moment can do it. But it has a limit: a database without an answer must not hold the end of core.
 * <p>
 * The work of each tenant has a thread of its own, because each tenant can have a database of its own. So a database that
 * does not answer takes no time from the writes of another tenant. A call of the database can wait for all time, and nobody
 * can end it from here. So the caller waits only for the result, and never for one of these threads.
 */
final class LastStates {

	private static final Log log = LogFactory.getLog(LastStates.class);

	/**
	 * The time for the writes of all tenants together. A run without its last state is failed some minutes later, so a longer
	 * wait does not help an operator who stops core.
	 */
	private static final Duration LIMIT = Duration.ofSeconds(10);

	private static final Duration TIME_BETWEEN_2_TRIES = Duration.ofMillis(50);

	/** The most run IDs in the log line, because a process can have some thousand runs. */
	private static final int MOST_NAMED_RUNS = 20;

	private final OpenRunRecords records;

	private final TenantRunner tenantRunner;

	private final ThreadFactory threads;

	private final LongSupplier nanoTime;

	/**
	 * @param threads  makes a thread for the writes of 1 tenant; it must not keep the JVM alive
	 * @param nanoTime the clock of the time limit, which gives nanoseconds as {@link System#nanoTime()} does; the threads of
	 *                 the writes read it too
	 */
	LastStates(OpenRunRecords records, TenantRunner tenantRunner, ThreadFactory threads, LongSupplier nanoTime) {
		this.records = records;
		this.tenantRunner = tenantRunner;
		this.threads = threads;
		this.nanoTime = nanoTime;
	}

	/**
	 * Returns when each run record has its last state, or after the limit. The log then has 1 line with the run IDs of the
	 * lost states. The engine must have no open run at the call. An open write of another thread counts too: the call waits
	 * for its end, and then it writes what came after it.
	 */
	void write() {
		long start = nanoTime.getAsLong();
		records.findUnwrittenRuns().keySet().forEach(tenant -> startTheWritesOf(tenant, start));
		while (!records.findUnwrittenRuns().isEmpty() && isInTheLimit(start) && pause()) {
			// The threads of the tenants write.
		}
		List<String> lost = records.findUnwrittenRuns().values().stream().flatMap(Collection::stream).sorted().toList();
		if (!lost.isEmpty()) {
			logTheLost(lost);
		}
	}

	private void startTheWritesOf(TenantId tenant, long start) {
		try {
			threads.newThread(() -> writeForThe(tenant, start)).start();
		}
		catch (RuntimeException | Error noThread) {
			logTheFailure(noThread);
		}
	}

	private void writeForThe(TenantId tenant, long start) {
		try {
			do {
				tenantRunner.run(tenant, records::writeStates);
			}
			while (records.findUnwrittenRuns().containsKey(tenant) && isInTheLimit(start) && pause());
		}
		catch (RuntimeException | Error failure) {
			logTheFailure(failure);
		}
	}

	/**
	 * Without a thread or without its tenant, the work of a tenant ends, and the log line of the lost states has its runs. The
	 * line here holds only the class of the exception, because its text can hold a value of a run.
	 */
	private static void logTheFailure(Throwable failure) {
		log.error("The write of the last states of 1 tenant failed with an exception of the class "
				+ failure.getClass().getName() + ".");
	}

	private boolean isInTheLimit(long start) {
		return nanoTime.getAsLong() - start < LIMIT.toNanos();
	}

	/** @return {@code false} when somebody interrupted the thread, which then does no more work */
	private static boolean pause() {
		try {
			Thread.sleep(TIME_BETWEEN_2_TRIES);
			return true;
		}
		catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	/** The run IDs are the only values of a run in the line. */
	private static void logTheLost(List<String> runs) {
		String named = runs.stream().limit(MOST_NAMED_RUNS).collect(Collectors.joining(", "));
		int others = runs.size() - MOST_NAMED_RUNS;
		log.warn("Core ends, and it did not write the last states of its runs, because the database did not do it in "
				+ LIMIT.toSeconds() + " seconds. Core shows each of these runs as failed some minutes later. The run IDs: "
				+ named + (others > 0 ? " and " + others + " others" : "") + ".");
	}

}
