package io.opencelium.core.monitoring.record;

import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicBoolean;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.tenant.TenantRunner;

/**
 * Only 1 write of the node states and of the end of a run is open at a time, so that an older state never replaces a
 * newer one. No caller sees a failure: the changes stay in memory, and the watch of the open runs tries the write
 * again.
 */
final class RunWrites {

	private static final Log log = LogFactory.getLog(RunWrites.class);

	private final String run;

	private final TenantId tenant;

	private final TenantRunner tenantRunner;

	private final ThreadFactory threads;

	private final Runnable write;

	private boolean open;

	private boolean requested;

	/** Only the thread with the right to write uses this field. */
	private boolean failing;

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

	/** Logs a failure here, inside the task of the tenant, so that the log line names the tenant. */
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

	/** The look for a request and the return of the right must be 1 step: else a request between them gets lost. */
	private synchronized boolean isRequestedAgain() {
		open = requested;
		requested = false;
		return open;
	}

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

	private void logTheFirst(Throwable failure) {
		if (failing) {
			return;
		}
		failing = true;
		// Only the class: the text of the exception can hold a value of the database.
		log.error("A write of the run record of the run " + run + " failed with an exception of the class "
				+ failure.getClass().getName() + ". Core tries it again until the database does it.");
	}

}
