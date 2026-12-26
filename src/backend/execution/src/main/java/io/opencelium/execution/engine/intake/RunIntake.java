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
import io.opencelium.execution.engine.shared.InternalErrors;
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

	private final RunExecution execution;

	private final ThreadFactory threads;

	/**
	 * @param jobMessages opens the bytes with the keys of the engine
	 * @param reports     gets each refused job message, and each change of a run
	 * @param clock       the clock for the latest start time
	 * @param preparation finds the mistakes of a workflow before the first request of its run
	 * @param execution   executes the workflow of a run without a mistake
	 * @param threads     makes the thread of each run, and the thread of each branch of a Parallel
	 */
	public RunIntake(JobMessageOpen jobMessages, RunReports reports, Clock clock, RunPreparation preparation,
			RunExecution execution, ThreadFactory threads) {
		this.jobMessages = jobMessages;
		this.reports = reports;
		this.clock = clock;
		this.preparation = preparation;
		this.execution = execution;
		this.threads = threads;
	}

	/**
	 * Accepts the job message of a run that can start now, and gives the run its own thread. The call does not wait for this
	 * thread. A job message that the engine cannot open gives only the report of the refusal, when its bytes still name a
	 * run. A job message that comes at the latest start time or later gives no report, because core knows this time itself.
	 * <p>
	 * The thread examines the full workflow before the first request of the run. With 1 mistake or more, the run is failed:
	 * the intake reports its end with all errors and with the alias of each node, and the run sends nothing. A run without a
	 * mistake executes on the same thread until its end, and each branch of a Parallel gets a thread of its own.
	 * <p>
	 * The examination of a large workflow needs time. So the thread compares the latest start time again directly before the
	 * start of the flow. A run that comes to its flow at this time or later sends nothing and gets no report.
	 * <p>
	 * An exception or a fault of the JVM is an internal error, also in the examination. The run is then failed with
	 * {@code internal-error}. The end of the thread closes the key of the run in each case.
	 *
	 * @param jobMessage the bytes as the transport got them, which can be changed or damaged
	 */
	public void start(byte[] jobMessage) {
		accept(jobMessage).ifPresent(this::startThread);
	}

	/**
	 * Stops 1 run, because an OpenCelium user wants it. The call does not wait for the end of the run, which comes as a
	 * report. A run whose flow did not start yet sends nothing, and the report of its end is its only one. Each other run
	 * starts no new node and sends no new request, but an open request comes to its end. A stop of a run that the engine does
	 * not have, or not any more, has no effect.
	 *
	 * @param run the run ID
	 */
	public void stop(String run) {
		throw new UnsupportedOperationException("The stop of a run is not implemented yet.");
	}

	/** Closes the key also when the thread does not start, for example without memory: only the thread closes it later. */
	private void startThread(OpenedJobMessage accepted) {
		try {
			threads.newThread(() -> run(accepted)).start();
		}
		catch (RuntimeException | Error failure) {
			accepted.key().close();
			throw failure;
		}
	}

	/**
	 * The work of the thread of 1 run. Each step gives its own internal error to the report of the end, so only a failure of
	 * this report itself comes to the end of the method. The run then has no other report, and the application log has the
	 * cause.
	 */
	private void run(OpenedJobMessage accepted) {
		JobMessage message = accepted.message();
		try (RunKey _ = accepted.key()) {
			List<ReportedError> errors = errorsOf(message);
			if (errors.isEmpty()) {
				execution.execute(accepted, clock, reports, threads);
			}
			else {
				reports.runEnded(new RunEndReport(message.run(), RunEndState.FAILED, errors,
						List.copyOf(message.nodes().keySet())));
			}
		}
		catch (RuntimeException | Error failure) {
			InternalErrors.ofRun(message.run(), failure);
		}
	}

	/** @return the mistakes of the workflow, or the internal error of their examination; empty for a correct workflow */
	private List<ReportedError> errorsOf(JobMessage message) {
		try {
			return preparation.errorsOf(message);
		}
		catch (RuntimeException | Error defect) {
			return List.of(InternalErrors.ofRun(message.run(), defect));
		}
	}

	/**
	 * Opens the job message and examines the latest start time for the first time. It reports a job message that it cannot
	 * open, when the bytes still name a run. It does not report a job message that comes too late, because core knows the
	 * latest start time itself. It closes the key of such a run.
	 *
	 * @param jobMessage the bytes as the transport got them, which can be changed or damaged
	 * @return the opened job message of a run that is before its latest start time, whose key the caller closes at the end
	 *         of the run; nothing when the run must not start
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
