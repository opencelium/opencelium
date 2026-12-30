package io.opencelium.core.dispatch.job;

import java.util.List;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

import io.opencelium.common.transport.RunStartData;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.dispatch.shared.RunLimitSettings;
import io.opencelium.core.dispatch.startdata.WaitingStartData;
import io.opencelium.core.monitoring.RunAtItsTurn;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.secrets.run.JobMessageTooLargeException;
import io.opencelium.core.secrets.run.SecretNotReadableException;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.workflow.WorkflowForStart;
import io.opencelium.core.workflow.WorkflowsForRuns;

@Service
public class RunJobs {

	private static final RunError SENDER_LOCKED = new RunError("sender-locked",
			"The OpenCelium user who started the run is locked or does not exist.");

	/**
	 * Names no connector and no global variable, because each OpenCelium user who can read the run record sees it. The
	 * log names the one with the secret, for the operator.
	 */
	private static final RunError DATA_NOT_READABLE = new RunError("data-not-readable",
			"Core cannot read or decrypt a secret or the start data of the run.");

	private static final RunError TRANSPORT_NOT_AVAILABLE = new RunError("transport-not-available",
			"The settings have a broker connection, and core cannot give the job message to the broker.");

	private static final String BROKER_HOST = "broker.host";

	private static final long BYTES_PER_MB = 1_048_576L;

	private final WorkflowsForRuns workflows;

	private final ResourceAccess access;

	private final RunChecks checks;

	private final SettingReader settings;

	private final WaitingStartData waitingStartData;

	private final RunJobMessages jobMessages;

	RunJobs(WorkflowsForRuns workflows, ResourceAccess access, RunChecks checks, SettingReader settings,
			WaitingStartData waitingStartData, RunJobMessages jobMessages) {
		this.workflows = workflows;
		this.access = access;
		this.checks = checks;
		this.settings = settings;
		this.waitingStartData = waitingStartData;
		this.jobMessages = jobMessages;
	}

	/**
	 * Core cannot send to a broker. With a broker host in the settings, a run must fail: a silent use of the engine of
	 * core would hide this from the installation admin.
	 */
	public boolean reachesAnEngine() {
		return settings.host(BROKER_HOST).isEmpty();
	}

	public RunJob make(RunAtItsTurn run) {
		try {
			return workflows.findLastVersion(run.workflowKey())
				.map(workflow -> examine(run, workflow))
				.orElseGet(RunJob.WithoutAWorkflow::new);
		}
		finally {
			// Also after a failed check: a run gets only 1 turn, so nothing reads its start data later.
			if (run.startedBy().hasStartData()) {
				waitingStartData.delete(run.run());
			}
		}
	}

	private RunJob examine(RunAtItsTurn run, WorkflowForStart workflow) {
		RunCheckResult checked = checks.check(workflow);
		List<RunError> errors = errorsOf(run, checked);
		if (!errors.isEmpty()) {
			return new RunJob.Refused(workflow.workflow(), errors);
		}
		if (!reachesAnEngine()) {
			return refused(workflow, TRANSPORT_NOT_AVAILABLE);
		}
		// Only these calls decrypt data, so a run with a reason against its start must not come here.
		if (!run.startedBy().hasStartData()) {
			return jobOf(run, workflow, checked, null);
		}
		return waitingStartData.read(run.run())
			.map(startData -> jobOf(run, workflow, checked, startData))
			.orElseGet(() -> refused(workflow, DATA_NOT_READABLE));
	}

	private RunJob jobOf(RunAtItsTurn run, WorkflowForStart workflow, RunCheckResult checked,
			@Nullable RunStartData startData) {
		byte[] jobMessage;
		try {
			jobMessage = jobMessages.make(run, workflow, checked, startData);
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

	private List<RunError> errorsOf(RunAtItsTurn run, RunCheckResult checked) {
		if (!run.startedBy().hasSender() || !access.isSenderLocked(run.senderId())) {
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

	private static RunError aboveTheLimit(int megabytes) {
		return new RunError("job-message-too-large", "The job message of the run is too large. The limit is " + megabytes
				+ " MB, from the setting " + RunLimitSettings.MAX_JOB_MESSAGE_SIZE_MB + ".");
	}

}
