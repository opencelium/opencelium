package io.opencelium.core.dispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workflow.WorkflowForStart;
import io.opencelium.core.workflow.WorkflowLookup;

/**
 * The start of a workflow. A start makes a run of the last saved version of the workflow, and the run waits until its
 * latest start time. The service calculates that time 1 time, from the time of the request and from the setting
 * {@value RunLimitSettings#MAX_WAIT_MINUTES}, so a later change of the setting does not change it.
 * <p>
 * Before the run waits, {@link RunChecks} examines if the owner of the workflow can do it. With an error, the run is
 * failed at once. Such a start has a run record too, so that the run record shows the result of each start.
 */
@Service
public class RunStartService {

	private final WorkflowLookup workflows;

	private final RunChecks checks;

	private final UsernameLookup users;

	private final SettingReader settings;

	private final RunService runs;

	private final Clock clock;

	RunStartService(WorkflowLookup workflows, RunChecks checks, UsernameLookup users, SettingReader settings,
			RunService runs, Clock clock) {
		this.workflows = workflows;
		this.checks = checks;
		this.users = users;
		this.settings = settings;
		this.runs = runs;
		this.clock = clock;
	}

	/**
	 * Starts a workflow of the current tenant for an OpenCelium user with the access level {@link AccessLevel#EXECUTE} or a
	 * higher one on it. The sender needs no role and no access level on the resources that the nodes use.
	 *
	 * @param sender the OpenCelium user who starts the workflow
	 * @param key    the workflow key
	 * @return the run record of the new run, which waits, or which is failed with the errors of the checks; nothing when no
	 *         workflow of the current tenant has the key and when the sender has no access to it, so that the caller cannot
	 *         tell the 2 cases apart. Core keeps no run record then, and also none after an exception.
	 * @throws org.springframework.security.access.AccessDeniedException when the access level of the sender on the workflow
	 *                                                                   is below {@link AccessLevel#EXECUTE}, and for a
	 *                                                                   sender that lost the role {@code ADMIN} or is
	 *                                                                   locked, as {@link WorkflowLookup#findForStart}
	 *                                                                   says
	 * @throws org.springframework.security.core.AuthenticationException when the sender has a sufficient access level and
	 *                                                                   was deleted after its login
	 * @throws IllegalStateException                                     when a stored value of the workflow, a stored ACL
	 *                                                                   entry of the workflow or of a connector, an item of
	 *                                                                   an invoker or the value of the setting is unreadable
	 */
	public Optional<RunView> start(UserPrincipal sender, String key) {
		Instant requestedAt = clock.instant();
		return workflows.findForStart(sender, key).map(workflow -> keepRun(workflow, sender, requestedAt));
	}

	private RunView keepRun(WorkflowForStart workflow, UserPrincipal sender, Instant requestedAt) {
		String username = users.usernamesOf(Set.of(sender.userId())).get(sender.userId());
		if (username == null) {
			throw new IllegalStateException("The sender of the start is no user of the current tenant.");
		}
		Duration maxWait = Duration.ofMinutes(settings.integer(RunLimitSettings.MAX_WAIT_MINUTES));
		StartedBy startedBy = StartedBy.user(username);
		Instant startBefore = requestedAt.plus(maxWait);
		List<RunError> errors = checks.errorsOf(workflow);
		return errors.isEmpty() ? runs.keepWaiting(workflow.workflow(), startedBy, requestedAt, startBefore)
				: runs.keepFailed(workflow.workflow(), startedBy, requestedAt, startBefore, errors);
	}

}
