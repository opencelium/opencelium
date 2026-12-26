package io.opencelium.core.dispatch;

import java.util.concurrent.ThreadFactory;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.monitoring.OpenRunRecords;
import io.opencelium.core.tenant.TenantRunner;

/**
 * Watches the open runs of this process. In each round, it asks for the write of the node states, and it gives the
 * transport each stop that the run records hold. Thus a stop through another core instance gets to the engine that has the
 * run.
 * <p>
 * The work of each tenant has a thread of its own, because each tenant can have a database of its own. So a database that
 * does not answer holds the work of its own tenant only. A tenant gets no second thread while its last one did not end.
 */
final class RunWatch {

	private final OpenRunRecords records;

	private final TenantRunner tenantRunner;

	private final JobMessageTransport transport;

	private final ThreadFactory threads;

	/** @param threads makes a thread for the work of 1 tenant in 1 round; the thread ends with this work */
	RunWatch(OpenRunRecords records, TenantRunner tenantRunner, JobMessageTransport transport, ThreadFactory threads) {
		this.records = records;
		this.tenantRunner = tenantRunner;
		this.transport = transport;
		this.threads = threads;
	}

	/** Starts the work of each tenant with an open run, and returns at once. It waits for no database. */
	void round() {
		throw new UnsupportedOperationException();
	}

}
