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
 * A call of the database can wait for all time, and nobody can end it from here. So each tenant has a thread of its own
 * that must not keep the JVM alive, and the end of core waits only for the result, never for one of these threads.
 */
final class LastStates {

	private static final Log log = LogFactory.getLog(LastStates.class);

	/** A run without its last state is failed some minutes later, so a longer wait does not help an operator. */
	private static final Duration LIMIT = Duration.ofSeconds(10);

	private static final Duration TIME_BETWEEN_2_TRIES = Duration.ofMillis(50);

	private static final int MOST_NAMED_RUNS = 20;

	private final OpenRunRecords records;

	private final TenantRunner tenantRunner;

	private final ThreadFactory threads;

	private final LongSupplier nanoTime;

	LastStates(OpenRunRecords records, TenantRunner tenantRunner, ThreadFactory threads, LongSupplier nanoTime) {
		this.records = records;
		this.tenantRunner = tenantRunner;
		this.threads = threads;
		this.nanoTime = nanoTime;
	}

	/** The engine must have no open run at the call: such a run always needs a later write. */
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

	private static void logTheFailure(Throwable failure) {
		// Only the class: the text of the exception can hold a value of a run.
		log.error("The write of the last states of 1 tenant failed with an exception of the class "
				+ failure.getClass().getName() + ".");
	}

	private boolean isInTheLimit(long start) {
		return nanoTime.getAsLong() - start < LIMIT.toNanos();
	}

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

	private static void logTheLost(List<String> runs) {
		String named = runs.stream().limit(MOST_NAMED_RUNS).collect(Collectors.joining(", "));
		int others = runs.size() - MOST_NAMED_RUNS;
		log.warn("Core ends, and it did not write the last states of its runs, because the database did not do it in "
				+ LIMIT.toSeconds() + " seconds. Core shows each of these runs as failed some minutes later. The run IDs: "
				+ named + (others > 0 ? " and " + others + " others" : "") + ".");
	}

}
