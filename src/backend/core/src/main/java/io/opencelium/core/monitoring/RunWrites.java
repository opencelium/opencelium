package io.opencelium.core.monitoring;

import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantRunner;

/**
 * Gives the writes of 1 run record their time and their thread. No 2 of them are open at the same time, so a write never
 * brings back a state that is older than the one of the write before it. A thread of the run only asks for a write, so a run
 * never waits for the database, also not for a database that does not answer.
 * <p>
 * No caller sees a failure of a write. The changes of a failed write stay in memory, and the watch of the open runs tries it
 * again. The application log has a line for the first failure, and the next line only for a failure after a successful
 * write. So a database that refuses for a long time does not fill the log.
 */
final class RunWrites {

	private static final Log log = LogFactory.getLog(RunWrites.class);

	private final String run;

	private final TenantId tenant;

	private final TenantRunner tenantRunner;

	private final ThreadFactory threads;

	private final Runnable write;

	/** A thread has the right to write, from before its start until the end of its last write. */
	private boolean open;

	/** A report asked for a write while another one was open. */
	private boolean requested;

	/** The last write failed. Only the thread with the right to write uses this field. */
	private boolean failing;

	/**
	 * @param run     the run ID, for the application log
	 * @param tenant  the tenant of the run record
	 * @param threads makes a thread for each write that a report of the engine asks for
	 * @param write   writes the changes that the run record does not have at this moment, or nothing without a change. It
	 *                runs for the tenant of the run record.
	 */
	RunWrites(String run, TenantId tenant, TenantRunner tenantRunner, ThreadFactory threads, Runnable write) {
		this.run = run;
		this.tenant = tenant;
		this.tenantRunner = tenantRunner;
		this.threads = threads;
		this.write = write;
	}

	TenantId tenant() {
		return tenant;
	}

	/**
	 * Starts a write on a thread of its own and returns at once. While another write is open, its thread does this one
	 * directly after it, also when the open one fails. The method throws no failure of the write, also not when the write gets
	 * no thread.
	 */
	void start() {
		synchronized (this) {
			if (open) {
				requested = true;
				return;
			}
			open = true;
		}
		try {
			threads.newThread(this::writeForTheTenant).start();
		}
		catch (RuntimeException | Error failure) {
			endBeforeTheWrite(failure);
		}
	}

	/**
	 * Writes on the thread of the caller, which can wait for the database for a long time. Nothing happens while another
	 * write is open.
	 *
	 * @return {@code true} when the write was successful, or when there was nothing to write; {@code false} when it failed,
	 *         and while another write is open: nobody knows its result yet
	 */
	boolean writeNow() {
		synchronized (this) {
			if (open) {
				return false;
			}
			open = true;
		}
		return writeForTheTenant();
	}

	private boolean writeForTheTenant() {
		AtomicBoolean successful = new AtomicBoolean();
		try {
			tenantRunner.run(tenant, () -> successful.set(writeUntilNoReportAsks()));
		}
		catch (RuntimeException | Error failure) {
			endBeforeTheWrite(failure);
		}
		return successful.get();
	}

	/**
	 * Logs a failure here, inside the task of the tenant, so that the log line names the tenant.
	 *
	 * @return {@code true} when the last write did not fail
	 */
	private boolean writeUntilNoReportAsks() {
		boolean successful;
		do {
			try {
				write.run();
				failing = false;
				successful = true;
			}
			catch (RuntimeException | Error failure) {
				logTheFirst(failure);
				successful = false;
			}
		}
		while (isRequestedAgain());
		return successful;
	}

	/** Gives back the right to write when no report asked for a write in the meantime. The 2 steps are 1. */
	private synchronized boolean isRequestedAgain() {
		open = requested;
		requested = false;
		return open;
	}

	/** The write got no thread, or its thread did not get the tenant. */
	private void endBeforeTheWrite(Throwable failure) {
		try {
			logTheFirst(failure);
		}
		finally {
			synchronized (this) {
				open = false;
			}
		}
	}

	/** The log line holds only the class of the exception, because its text can hold a value of the database. */
	private void logTheFirst(Throwable failure) {
		if (failing) {
			return;
		}
		failing = true;
		log.error("A write of the run record of the run " + run + " failed with an exception of the class "
				+ failure.getClass().getName() + ". Core tries it again until the database does it.");
	}

}
