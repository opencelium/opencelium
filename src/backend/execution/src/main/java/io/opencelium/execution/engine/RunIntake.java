package io.opencelium.execution.engine;

import java.time.Clock;
import java.util.Optional;

import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;

/**
 * The first building block of the engine: it accepts the job message of a run from the transport, in the same way in each
 * application. The host application makes the object, because it implements the contracts of the keys and of the reports.
 */
public final class RunIntake {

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
	 * Opens the job message and examines the latest start time. It reports a job message that it cannot open, when the
	 * bytes still name a run. It does not report a job message that comes too late, because core knows the latest start time
	 * itself.
	 *
	 * @param jobMessage the bytes as the transport got them, which can be changed or damaged
	 * @return the opened job message of a run that can start now; nothing when the run must not start
	 */
	public Optional<OpenedJobMessage> accept(byte[] jobMessage) {
		throw new UnsupportedOperationException();
	}

}
