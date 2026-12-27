package io.opencelium.core.dispatch.watch;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadFactory;
import java.util.function.Consumer;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.tenant.TenantRunner;

/**
 * Watches the open runs of this process. In each round, it asks for the write of the node states and of the signs of life,
 * and it gives the transport each stop that the run records hold. Thus a stop through another core instance gets to the
 * engine that has the run. It also stops each run that is cut off from its run record: when the database does not answer,
 * these are all runs of its tenant, and when only the writes of 1 run fail, it is only this run. A run is an open run from
 * its turn on, so a round also asks for the signs of life of the runs that wait for the engine.
 * <p>
 * The work of each tenant has a thread of its own, because each tenant can have a database of its own. So a database that
 * does not answer holds the work of its own tenant only. A tenant gets no second thread while its last one did not end.
 * <p>
 * A failure ends only the work of its tenant in this round, and the next round tries it again. The application log has a
 * line for the first failure of a tenant, and the next line only for a failure after successful work.
 */
final class RunWatch {

	private static final Log log = LogFactory.getLog(RunWatch.class);

	private final OpenRunRecords records;

	private final TenantRunner tenantRunner;

	private final JobMessageTransport transport;

	private final Consumer<Set<String>> stopOfCutOffRuns;

	private final ThreadFactory threads;

	/** Each tenant whose work did not end. */
	private final Set<TenantId> atWork = ConcurrentHashMap.newKeySet();

	/** Each tenant whose last work failed. */
	private final Set<TenantId> failing = ConcurrentHashMap.newKeySet();

	/**
	 * @param stopOfCutOffRuns gets the run ID of each run of this process that is cut off from its run record, in each round
	 *                         again until the run ends. It must not wait for the end of a run.
	 * @param threads          makes a thread for the work of 1 tenant in 1 round; the thread ends with this work
	 */
	RunWatch(OpenRunRecords records, TenantRunner tenantRunner, JobMessageTransport transport,
			Consumer<Set<String>> stopOfCutOffRuns, ThreadFactory threads) {
		this.records = records;
		this.tenantRunner = tenantRunner;
		this.transport = transport;
		this.stopOfCutOffRuns = stopOfCutOffRuns;
		this.threads = threads;
	}

	/**
	 * Starts the work of each tenant with an open run, and returns at once. It waits for no database. So the look for the
	 * runs that are cut off is on this thread: the thread of their tenant can wait for the database at this moment.
	 */
	void round() {
		Set<TenantId> tenants = records.tenants();
		// Without this, the log would leave out the next failure of a tenant whose runs ended after a failure.
		failing.retainAll(tenants);
		tenants.stream().filter(atWork::add).forEach(this::startTheWork);
		Set<String> cutOff = records.findCutOffRuns();
		if (!cutOff.isEmpty()) {
			stopOfCutOffRuns.accept(cutOff);
		}
	}

	private void startTheWork(TenantId tenant) {
		try {
			threads.newThread(() -> work(tenant)).start();
		}
		catch (RuntimeException | Error failure) {
			atWork.remove(tenant);
			logTheFirst(tenant, failure);
		}
	}

	private void work(TenantId tenant) {
		try {
			tenantRunner.run(tenant, () -> writeStatesAndGiveStops(tenant));
		}
		catch (RuntimeException | Error failure) {
			logTheFirst(tenant, failure);
		}
		finally {
			atWork.remove(tenant);
		}
	}

	/** Logs a failure here, inside the task of the tenant, so that the log line names the tenant. */
	private void writeStatesAndGiveStops(TenantId tenant) {
		try {
			records.writeStatesAndFindStops().forEach(transport::stop);
			records.writeSignsOfWaitingRuns();
			failing.remove(tenant);
		}
		catch (RuntimeException | Error failure) {
			logTheFirst(tenant, failure);
		}
	}

	/** The log line holds only the class of the exception, because its text can hold a value of a run. */
	private void logTheFirst(TenantId tenant, Throwable failure) {
		if (failing.add(tenant)) {
			log.error("The watch of the open runs failed with an exception of the class " + failure.getClass().getName()
					+ ". It tries again in each round. Until then, the engine gets no stop from another core instance.");
		}
	}

}
