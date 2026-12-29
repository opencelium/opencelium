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

final class RunWatch {

	private static final Log log = LogFactory.getLog(RunWatch.class);

	private final OpenRunRecords records;

	private final TenantRunner tenantRunner;

	private final JobMessageTransport transport;

	private final Consumer<Set<String>> stopOfCutOffRuns;

	private final ThreadFactory threads;

	/** No second thread for a tenant: else a database that does not answer gets 1 more waiting thread in each round. */
	private final Set<TenantId> atWork = ConcurrentHashMap.newKeySet();

	private final Set<TenantId> failing = ConcurrentHashMap.newKeySet();

	RunWatch(OpenRunRecords records, TenantRunner tenantRunner, JobMessageTransport transport,
			Consumer<Set<String>> stopOfCutOffRuns, ThreadFactory threads) {
		this.records = records;
		this.tenantRunner = tenantRunner;
		this.transport = transport;
		this.stopOfCutOffRuns = stopOfCutOffRuns;
		this.threads = threads;
	}

	/**
	 * This thread must wait for no database and for no end of a run. It looks for the cut-off runs itself, because the
	 * thread of their tenant can wait for the database at this moment.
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

	private void logTheFirst(TenantId tenant, Throwable failure) {
		if (failing.add(tenant)) {
			// Only the class: the text of the exception can hold a value of a run.
			log.error("The watch of the open runs failed with an exception of the class " + failure.getClass().getName()
					+ ". It tries again in each round. Until then, the engine gets no stop from another core instance.");
		}
	}

}
