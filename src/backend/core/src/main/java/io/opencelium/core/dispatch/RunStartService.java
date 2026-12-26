package io.opencelium.core.dispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.secrets.run.JobMessageTooLargeException;
import io.opencelium.core.secrets.run.SecretNotReadableException;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workflow.WorkflowForStart;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;

/**
 * The start of a workflow. A start makes a run of the last saved version of the workflow, and the run waits until its
 * latest start time. The service calculates that time 1 time, from the time of the request and from the setting
 * {@value RunLimitSettings#MAX_WAIT_MINUTES}, so a later change of the setting does not change it.
 * <p>
 * Before the run waits, {@link RunChecks} examines if the owner of the workflow can do it. With an error, the run is
 * failed at once. Such a start has a run record too, so that the run record shows the result of each start.
 * <p>
 * Without an error, the start makes the job message first, then the run record, and then it gives the job message to the
 * transport. So a job message that core cannot make leaves no waiting run behind, and the engine never reports on a run
 * that core does not know. A run is failed when its data is too large for a job message, and when core cannot read or
 * decrypt a secret of the run.
 * <p>
 * 2 installation settings limit the size of the job messages. A run is failed when its job message is above the first
 * limit, or when {@link WaitingRuns} has no space for it. A run is also failed when the settings have a broker host: core
 * cannot send to a broker, and its own engine must not get the run without a sign for the installation admin. The start
 * reads these settings for each run, so a change applies to later runs only.
 */
@Service
public class RunStartService {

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

	private final StartPlaces places;

	private final WorkflowLookup workflows;

	private final RunChecks checks;

	private final UsernameLookup users;

	private final SettingReader settings;

	private final RunJobMessages jobMessages;

	private final WaitingRuns waitingRuns;

	private final RunService runs;

	private final JobMessageTransport transport;

	private final Clock clock;

	RunStartService(StartPlaces places, WorkflowLookup workflows, RunChecks checks, UsernameLookup users,
			SettingReader settings, RunJobMessages jobMessages, WaitingRuns waitingRuns, RunService runs,
			JobMessageTransport transport, Clock clock) {
		this.places = places;
		this.workflows = workflows;
		this.checks = checks;
		this.users = users;
		this.settings = settings;
		this.jobMessages = jobMessages;
		this.waitingRuns = waitingRuns;
		this.runs = runs;
		this.transport = transport;
		this.clock = clock;
	}

	/**
	 * Starts a workflow of the current tenant for an OpenCelium user with the access level {@link AccessLevel#EXECUTE} or a
	 * higher one on it. The sender needs no role and no access level on the resources that the nodes use.
	 * <p>
	 * The result is the run record from before the transport got the job message, so a run whose job message the transport
	 * gets always waits. The engine can refuse the job message or the workflow a moment later, and only a read of the run
	 * record shows it. An engine behind a broker refuses them after the end of the start, so a start gives the same result
	 * for each transport.
	 * <p>
	 * Core does only a few starts at the same time, and a start waits some seconds for a free place. It takes its place
	 * before the read of the workflow, because each workflow in memory counts too.
	 *
	 * @param sender the OpenCelium user who starts the workflow
	 * @param key    the workflow key
	 * @return the run record of the new run, which waits, or which is failed with its errors; nothing when no
	 *         workflow of the current tenant has the key and when the sender has no access to it, so that the caller cannot
	 *         tell the 2 cases apart. Core keeps no run record then. After an exception, it keeps one only when the
	 *         transport failed.
	 * @throws StartsBusyException                                       when no place got free in time; core read no
	 *                                                                   workflow and kept no run record
	 * @throws org.springframework.security.access.AccessDeniedException when the access level of the sender on the workflow
	 *                                                                   is below {@link AccessLevel#EXECUTE}, and for a
	 *                                                                   sender that lost the role {@code ADMIN} or is
	 *                                                                   locked, as {@link WorkflowLookup#findForStart}
	 *                                                                   says
	 * @throws org.springframework.security.core.AuthenticationException when the sender has a sufficient access level and
	 *                                                                   was deleted after its login
	 * @throws IllegalStateException                                     when a stored value of the workflow, a stored ACL
	 *                                                                   entry of the workflow, of a connector or of a
	 *                                                                   global variable, the stored proxy of a connector, an
	 *                                                                   item of an invoker, the stored value of a global
	 *                                                                   variable or the value of a setting is unreadable
	 */
	public Optional<RunView> start(UserPrincipal sender, String key) {
		// The precision of a stored run record, so that the job message has the same latest start time.
		Instant requestedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
		return places.inAPlace(
				() -> workflows.findForStart(sender, key).map(workflow -> keepRun(workflow, sender, requestedAt)));
	}

	private RunView keepRun(WorkflowForStart workflow, UserPrincipal sender, Instant requestedAt) {
		String username = users.usernamesOf(Set.of(sender.userId())).get(sender.userId());
		if (username == null) {
			throw new IllegalStateException("The sender of the start is no user of the current tenant.");
		}
		Duration maxWait = Duration.ofMinutes(settings.integer(RunLimitSettings.MAX_WAIT_MINUTES));
		var start = new Start(runs.newRunId(), workflow.workflow(), StartedBy.user(username), requestedAt,
				requestedAt.plus(maxWait));
		RunCheckResult checked = checks.check(workflow);
		if (!checked.errors().isEmpty()) {
			return keepFailed(start, checked.errors());
		}
		// Before the job message, because no engine would get it.
		if (settings.host(BROKER_HOST).isPresent()) {
			return keepFailed(start, List.of(TRANSPORT_NOT_AVAILABLE));
		}
		byte[] jobMessage;
		try {
			jobMessage = jobMessages.make(start.run(), workflow, checked, start.startedBy(), start.startBefore());
		}
		catch (JobMessageTooLargeException tooLarge) {
			return keepFailed(start, List.of(RunChecks.DATA_TOO_LARGE));
		}
		catch (SecretNotReadableException notReadable) {
			return keepFailed(start, List.of(DATA_NOT_READABLE));
		}
		return keepWithinTheLimits(start, jobMessage);
	}

	/**
	 * Gives the job message to the transport when the 2 limits of the size permit it, and keeps a failed run else. The run
	 * has its space before the run record, so that 2 starts at the same time cannot use the same space. It gives the space
	 * back when the engine does not get the job message because of an exception.
	 */
	private RunView keepWithinTheLimits(Start start, byte[] jobMessage) {
		int maxSize = settings.integer(RunLimitSettings.MAX_JOB_MESSAGE_SIZE_MB);
		if (jobMessage.length > maxSize * BYTES_PER_MB) {
			return keepFailed(start, List.of(new RunError("job-message-too-large",
					"The job message of the run is too large."
							+ limitOf(RunLimitSettings.MAX_JOB_MESSAGE_SIZE_MB, maxSize))));
		}
		int maxWaitingSize = settings.integer(RunLimitSettings.MAX_WAITING_SIZE_MB);
		if (!waitingRuns.add(start.run(), jobMessage.length, start.startBefore(), maxWaitingSize * BYTES_PER_MB)) {
			return keepFailed(start, List.of(new RunError("too-many-waiting",
					"The job messages of this run and of all waiting runs together are too large."
							+ limitOf(RunLimitSettings.MAX_WAITING_SIZE_MB, maxWaitingSize))));
		}
		try {
			RunView waiting = runs.keepWaiting(start.run(), start.workflow(), start.startedBy(), start.requestedAt(),
					start.startBefore());
			transport.send(jobMessage);
			return waiting;
		}
		catch (RuntimeException | Error failure) {
			waitingRuns.remove(start.run());
			throw failure;
		}
	}

	private RunView keepFailed(Start start, List<RunError> errors) {
		return runs.keepFailed(start.run(), start.workflow(), start.startedBy(), start.requestedAt(),
				start.startBefore(), errors);
	}

	/** The end of a message: it names the setting, so that an installation admin knows what to change. */
	private static String limitOf(String settingKey, int megabytes) {
		return " The limit is " + megabytes + " MB, from the setting " + settingKey + ".";
	}

	/**
	 * What a start knows of its run before the result: the parameters of {@link RunService#keepWaiting} and of
	 * {@link RunService#keepFailed}.
	 */
	private record Start(String run, WorkflowRevision workflow, StartedBy startedBy, Instant requestedAt,
			Instant startBefore) {

	}

}
