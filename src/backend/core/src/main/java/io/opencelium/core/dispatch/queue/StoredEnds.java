package io.opencelium.core.dispatch.queue;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;

import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.monitoring.RunEndListener;

/// Tells the queue and the engine that a run record has the end of its run.
@Component
final class StoredEnds implements RunEndListener, SmartInitializingSingleton {

	private static final Log log = LogFactory.getLog(StoredEnds.class);

	private final QueueSignal signal;

	/// A provider, because the transport needs the engine, and the engine needs the run records, which call this object.
	private final ObjectProvider<JobMessageTransport> transports;

	private volatile @Nullable JobMessageTransport transport;

	StoredEnds(QueueSignal signal, ObjectProvider<JobMessageTransport> transports) {
		this.signal = signal;
		this.transports = transports;
	}

	/// Only here: a late write can call after the close of core, and a provider then makes new beans, with the working
	/// file.
	@Override
	public void afterSingletonsInstantiated() {
		transport = transports.getObject();
	}

	@Override
	public void endIsStored(String run) {
		// The report of the end gives a signal too, but the next run of the same workflow can wait until this end is in
		// the database.
		signal.give();
		// No run ends before the start of core is complete.
		JobMessageTransport engine = transport;
		if (engine == null) {
			return;
		}
		try {
			engine.confirmEnd(run);
		}
		catch (RuntimeException failure) {
			// Only the class, and no second try of the write: the run record has the end already.
			log.warn("The engine did not delete the data of the run " + run + " from its working file, with an exception of"
					+ " the class " + failure.getClass().getName() + ".");
		}
	}

}
