package io.opencelium.core.dispatch.job;

import java.util.List;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.monitoring.RunAtItsTurn;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.secrets.run.JobMessageTooLargeException;
import io.opencelium.core.secrets.run.SecretNotReadableException;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.workflow.WorkflowForStart;
import io.opencelium.core.workflow.WorkflowsForRuns;

/**
 * Examines a run at its turn and makes its job message. It reads the last saved version of the workflow, does the checks
 * with the sender and with the owner of the workflow, and gathers the data. This is the only class of this part that the
 * queue uses.
 * <p>
 * A run without an error in the checks can still have a reason against its start: the settings have a broker host, core
 * cannot read a secret, or the data or the job message is above its limit. Core cannot send to a broker, and its own engine
 * must not get the run without a sign for the installation admin. This class reads the settings at each call, so a change
 * applies to each run that gets its turn later.
 */
@Service
public class RunJobs {

	private static final RunError SENDER_LOCKED = new RunError("sender-locked",
			"The OpenCelium user who started the run is locked or does not exist.");

	/**
	 * It names no connector and no global variable, because each OpenCelium user who can read the run record sees it. For
	 * the operator, the log has a warning with the run ID and the connector key or the name of the global variable.
	 */
	private static final RunError DATA_NOT_READABLE = new RunError("data-not-readable",
			"Core cannot read or decrypt a secret of the run.");

	private static final RunError TRANSPORT_NOT_AVAILABLE = new RunError("transport-not-available",
			"The settings have a broker connection, and core cannot give the job message to the broker.");

	/** The setting key of the broker host. Only a value of this setting makes a broker connection. */
	private static final String BROKER_HOST = "broker.host";

	private static final long BYTES_PER_MB = 1_048_576L;

	private final WorkflowsForRuns workflows;

	private final ResourceAccess access;

	private final RunChecks checks;

	private final SettingReader settings;

	private final RunJobMessages jobMessages;

	RunJobs(WorkflowsForRuns workflows, ResourceAccess access, RunChecks checks, SettingReader settings,
			RunJobMessages jobMessages) {
		this.workflows = workflows;
		this.access = access;
		this.checks = checks;
		this.settings = settings;
		this.jobMessages = jobMessages;
	}

	/**
	 * Tells if a job message can get to an engine now. While the settings have a broker host, {@link #make} refuses each run,
	 * so the caller needs no place for a run then.
	 *
	 * @throws IllegalStateException when the stored value of the setting is unreadable
	 */
	public boolean reachesAnEngine() {
		return settings.host(BROKER_HOST).isEmpty();
	}

	/**
	 * @param run a run of the current tenant that got its turn
	 * @return the job message, or why the run does not start
	 * @throws IllegalStateException when a stored value of the workflow, a stored ACL entry of a connector or of a global
	 *                               variable, the stored proxy of a connector, an item of an invoker, the stored value of a
	 *                               global variable or the value of a setting is unreadable
	 */
	public RunJob make(RunAtItsTurn run) {
		return workflows.findLastVersion(run.workflowKey())
			.map(workflow -> examine(run, workflow))
			.orElseGet(RunJob.WithoutAWorkflow::new);
	}

	private RunJob examine(RunAtItsTurn run, WorkflowForStart workflow) {
		RunCheckResult checked = checks.check(workflow);
		List<RunError> errors = errorsOf(run.senderId(), checked);
		if (!errors.isEmpty()) {
			return new RunJob.Refused(workflow.workflow(), errors);
		}
		// Before the job message, because no engine would get it.
		if (!reachesAnEngine()) {
			return refused(workflow, TRANSPORT_NOT_AVAILABLE);
		}
		byte[] jobMessage;
		try {
			jobMessage = jobMessages.make(run.run(), workflow, checked, run.startedBy(), run.startBefore());
		}
		catch (JobMessageTooLargeException tooLarge) {
			return refused(workflow, RunChecks.DATA_TOO_LARGE);
		}
		catch (SecretNotReadableException notReadable) {
			return refused(workflow, DATA_NOT_READABLE);
		}
		int maxSize = settings.integer(RunLimitSettings.MAX_JOB_MESSAGE_SIZE_MB);
		return jobMessage.length > maxSize * BYTES_PER_MB ? refused(workflow, aboveTheLimit(maxSize))
				: new RunJob.Ready(workflow.workflow(), jobMessage);
	}

	/**
	 * Puts the reason about the sender before the errors of the checks. The size of the data is a reason only for a run
	 * without another one, so it is no reason with a locked sender.
	 */
	private List<RunError> errorsOf(String senderId, RunCheckResult checked) {
		if (!access.isSenderLocked(senderId)) {
			return checked.errors();
		}
		return Stream
			.concat(Stream.of(SENDER_LOCKED),
					checked.errors().stream().filter(error -> !error.equals(RunChecks.DATA_TOO_LARGE)))
			.limit(RunChecks.MAX_ERRORS)
			.toList();
	}

	private static RunJob refused(WorkflowForStart workflow, RunError reason) {
		return new RunJob.Refused(workflow.workflow(), List.of(reason));
	}

	/** The message names the setting, so that an installation admin knows what to change. */
	private static RunError aboveTheLimit(int megabytes) {
		return new RunError("job-message-too-large", "The job message of the run is too large. The limit is " + megabytes
				+ " MB, from the setting " + RunLimitSettings.MAX_JOB_MESSAGE_SIZE_MB + ".");
	}

}
