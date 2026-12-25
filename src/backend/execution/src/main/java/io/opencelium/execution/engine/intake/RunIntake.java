package io.opencelium.execution.engine.intake;

import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadFactory;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import io.opencelium.common.transport.JobMessage;
import io.opencelium.common.transport.JobMessageStart;
import io.opencelium.common.transport.ReportedError;
import io.opencelium.common.transport.RunEndReport;
import io.opencelium.common.transport.RunEndState;
import io.opencelium.common.transport.RunReports;
import io.opencelium.execution.secrets.JobMessageOpen;
import io.opencelium.execution.secrets.OpenedJobMessage;
import io.opencelium.execution.secrets.RunKey;

/**
 * The first building block of the engine: it accepts the job message of a run from the transport and starts the run, in the
 * same way in each application. The host application makes the object, because it implements the contracts of the keys and
 * of the reports.
 */
public final class RunIntake {

	private static final Log LOG = LogFactory.getLog(RunIntake.class);

	private final JobMessageOpen jobMessages;

	private final RunReports reports;

	private final Clock clock;

	private final RunPreparation preparation;

	private final ThreadFactory threads;

	/**
	 * @param jobMessages opens the bytes with the keys of the engine
	 * @param reports     gets each refused job message and the end of each run
	 * @param clock       the clock for the latest start time
	 * @param preparation finds the mistakes of a workflow before the first request of its run
	 * @param threads     makes the thread of each run
	 */
	public RunIntake(JobMessageOpen jobMessages, RunReports reports, Clock clock, RunPreparation preparation,
			ThreadFactory threads) {
		this.jobMessages = jobMessages;
		this.reports = reports;
		this.clock = clock;
		this.preparation = preparation;
		this.threads = threads;
	}

	/**
	 * @param jobMessages opens the bytes with the keys of the engine
	 * @param reports     gets each refused job message, and each change of a run
	 * @param clock       the clock for the latest start time
	 * @param preparation finds the mistakes of a workflow before the first request of its run
	 * @param execution   executes the workflow of a run without a mistake
	 * @param threads     makes the thread of each run
	 */
	public RunIntake(JobMessageOpen jobMessages, RunReports reports, Clock clock, RunPreparation preparation,
			RunExecution execution, ThreadFactory threads) {
		this(jobMessages, reports, clock, preparation, threads);
	}

	/**
	 * Accepts the job message of a run that can start now, and gives the run its own thread. The call does not wait for this
	 * thread. A job message that the engine cannot open gives only the report of the refusal, when its bytes still name a
	 * run. A job message that comes at the latest start time or later gives no report, because core knows this time itself.
	 * <p>
	 * The thread examines the full workflow before the first request of the run. With 1 mistake or more, the run is failed:
	 * the intake reports its end with all errors and with the alias of each node, and the run sends nothing. A run without a
	 * mistake gets no report and waits until its latest start time, because no engine executes a run yet. The same applies
	 * to a run without a mistake that needs something that this version of the engine does not support yet. The end of the
	 * thread closes the key of the run in each case, also after an exception. Such an exception gives a log line and no
	 * report, and the run waits.
	 *
	 * @param jobMessage the bytes as the transport got them, which can be changed or damaged
	 */
	public void start(byte[] jobMessage) {
		accept(jobMessage).ifPresent(this::startThread);
	}

	/** Closes the key also when the thread does not start, for example without memory: only the thread closes it later. */
	private void startThread(OpenedJobMessage accepted) {
		try {
			threads.newThread(() -> prepare(accepted)).start();
		}
		catch (RuntimeException | Error failure) {
			accepted.key().close();
			throw failure;
		}
	}

	/**
	 * The work of the thread of 1 run. The preparation and the report can fail. The log line holds only the class of the
	 * exception, because its text can hold a value of the workflow or of the database.
	 */
	private void prepare(OpenedJobMessage accepted) {
		JobMessage message = accepted.message();
		try (RunKey _ = accepted.key()) {
			List<ReportedError> errors = preparation.errorsOf(message);
			if (!errors.isEmpty()) {
				reports.runEnded(new RunEndReport(message.run(), RunEndState.FAILED, errors,
						List.copyOf(message.nodes().keySet())));
			}
		}
		catch (RuntimeException failure) {
			LOG.error("The run " + message.run() + " ended before its first request with an exception of the class "
					+ failure.getClass().getName() + ".");
		}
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
	Optional<OpenedJobMessage> accept(byte[] jobMessage) {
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
