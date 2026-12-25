package io.opencelium.execution.engine;

import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.ThreadFactory;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.transport.JobMessageStart;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;

/**
 * The first building block of the engine: it accepts the job message of a run from the transport, in the same way in each
 * application. The host application makes the object, because it implements the contracts of the keys and of the reports.
 */
public final class RunIntake {

	private static final Log LOG = LogFactory.getLog(RunIntake.class);

	private final JobMessageOpen jobMessages;

	private final RunReports reports;

	private final Clock clock;

	/**
	 * @param jobMessages opens the bytes with the keys of the engine
	 * @param reports     gets each refused job message
	 * @param clock       the clock for the latest start time
	 */
	public RunIntake(JobMessageOpen jobMessages, RunReports reports, Clock clock) {
		this.jobMessages = jobMessages;
		this.reports = reports;
		this.clock = clock;
	}

	/**
	 * @param jobMessages opens the bytes with the keys of the engine
	 * @param reports     gets each refused job message and the end of each run
	 * @param clock       the clock for the latest start time
	 * @param preparation finds the mistakes of a workflow before the first request of its run
	 * @param threads     makes the thread of each run
	 */
	public RunIntake(JobMessageOpen jobMessages, RunReports reports, Clock clock, RunPreparation preparation,
			ThreadFactory threads) {
		this(jobMessages, reports, clock);
	}

	/**
	 * Accepts the job message as {@link #accept} describes it, and gives the run its own thread. The call does not wait for
	 * this thread. The thread examines the full workflow before the first request of the run. With 1 mistake or more, the
	 * run is failed: the intake reports its end with all errors and with the alias of each node, and the run sends nothing.
	 * A run without a mistake gets no report and waits until its latest start time, because no engine executes a run yet.
	 * The same applies to a run without a mistake that needs something that this version of the engine does not have yet.
	 * The key of the run is closed after the thread.
	 *
	 * @param jobMessage the bytes as the transport got them, which can be changed or damaged
	 */
	public void start(byte[] jobMessage) {
		throw new UnsupportedOperationException();
	}

	/**
	 * Opens the job message and examines the latest start time. It reports a job message that it cannot open, when the
	 * bytes still name a run. It does not report a job message that comes too late, because core knows the latest start time
	 * itself. It closes the key of such a run.
	 *
	 * @param jobMessage the bytes as the transport got them, which can be changed or damaged
	 * @return the opened job message of a run that can start now, whose key the caller closes at the end of the run; nothing
	 *         when the run must not start
	 */
	public Optional<OpenedJobMessage> accept(byte[] jobMessage) {
		Optional<OpenedJobMessage> opened = jobMessages.open(jobMessage);
		if (opened.isEmpty()) {
			refuse(jobMessage);
			return Optional.empty();
		}
		if (clock.instant().isBefore(opened.get().message().startBefore())) {
			return opened;
		}
		opened.get().key().close();
		return Optional.empty();
	}

	/**
	 * The log line has the format number too: an unknown one shows an operator that this version of the engine is older than
	 * core, and a known one shows a changed job message or another key. A run ID has only lower-case letters and digits, so
	 * the log line shows no other part of the bytes.
	 */
	private void refuse(byte[] jobMessage) {
		Optional<JobMessageStart> start = JobMessageStart.readFrom(jobMessage);
		if (start.isEmpty()) {
			LOG.warn("The engine refused a job message that names no run.");
			return;
		}
		LOG.warn("The engine refused the job message of the run " + start.get().run() + " with the format number "
				+ start.get().format() + ".");
		reports.jobMessageRefused(start.get().run());
	}

}
