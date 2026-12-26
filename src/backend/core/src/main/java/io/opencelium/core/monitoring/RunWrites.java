package io.opencelium.core.monitoring;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ThreadFactory;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantRunner;

/**
 * Writes the changes of 1 run to its run record, outside the thread of the run. So a run never waits for the database, also
 * not for a database that does not answer. The writes keep their order: each one starts after the end of the write before
 * it, also when that write failed or never got its thread.
 * <p>
 * No caller waits for a write, so a caller sees no failure of it. The application log has a line for each write that did
 * not change the run record because of a failure.
 */
final class RunWrites {

	private static final Log log = LogFactory.getLog(RunWrites.class);

	private final String run;

	private final TenantId tenant;

	private final TenantRunner tenantRunner;

	private final ThreadFactory threads;

	private CompletableFuture<Void> last = CompletableFuture.completedFuture(null);

	/**
	 * @param run     the run ID, for the application log
	 * @param tenant  the tenant of the run record
	 * @param threads makes a thread for each write
	 */
	RunWrites(String run, TenantId tenant, TenantRunner tenantRunner, ThreadFactory threads) {
		this.run = run;
		this.tenant = tenant;
		this.tenantRunner = tenantRunner;
		this.threads = threads;
	}

	/**
	 * Adds a write and returns at once. It throws no failure of the write, also not when the write gets no thread.
	 *
	 * @param change changes the run record. It runs for the tenant of the run record.
	 */
	synchronized void add(Runnable change) {
		last = last.<Void>handleAsync((_, _) -> {
			tenantRunner.run(tenant, () -> write(change));
			return null;
		}, write -> threads.newThread(write).start()).exceptionally(this::logBeforeTheChange);
	}

	/** Logs a failure of the change here, inside the task of the tenant, so that the log line names the tenant. */
	private void write(Runnable change) {
		try {
			change.run();
		}
		catch (RuntimeException | Error failure) {
			log(failure);
		}
	}

	/**
	 * Logs a failure that comes before the change: the write gets no thread, or its thread does not get the tenant. The
	 * future puts such a failure into an exception of its own.
	 */
	private Void logBeforeTheChange(Throwable failure) {
		log(failure instanceof CompletionException && failure.getCause() != null ? failure.getCause() : failure);
		return null;
	}

	/** The log line holds only the class of the exception, because its text can hold a value of the database. */
	private void log(Throwable failure) {
		log.error("A write of the run record of the run " + run + " failed with an exception of the class "
				+ failure.getClass().getName() + ".");
	}

}
