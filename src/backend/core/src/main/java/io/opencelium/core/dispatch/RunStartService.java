package io.opencelium.core.dispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.user.UsernameLookup;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;

/**
 * The start of a workflow. A start makes a run of the last saved version of the workflow, and the run waits until its
 * latest start time. The service calculates that time 1 time, from the time of the request and from the setting
 * {@value RunLimitSettings#MAX_WAIT_MINUTES}, so a later change of the setting does not change it.
 */
@Service
public class RunStartService {

	private final WorkflowLookup workflows;

	private final UsernameLookup users;

	private final SettingReader settings;

	private final RunService runs;

	private final Clock clock;

	RunStartService(WorkflowLookup workflows, UsernameLookup users, SettingReader settings, RunService runs,
			Clock clock) {
		this.workflows = workflows;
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
	 * @return the run record of the new run; nothing when no workflow of the current tenant has the key and when the sender
	 *         has no access to it, so that the caller cannot tell the 2 cases apart. Core keeps no run record then, and also
	 *         none after an exception of the access control.
	 * @throws org.springframework.security.access.AccessDeniedException when the access level of the sender on the workflow
	 *                                                                   is below {@link AccessLevel#EXECUTE}, and for a
	 *                                                                   sender that lost the role {@code ADMIN} or is
	 *                                                                   locked, as {@link WorkflowLookup#findForStart}
	 *                                                                   says
	 * @throws org.springframework.security.core.AuthenticationException when the sender has a sufficient access level and
	 *                                                                   was deleted after its login
	 * @throws IllegalStateException                                     when a stored ACL entry of the workflow or the value
	 *                                                                   of the setting is unreadable
	 */
	public Optional<RunView> start(UserPrincipal sender, String key) {
		Instant requestedAt = clock.instant();
		return workflows.findForStart(sender, key).map(workflow -> keepRun(workflow, sender, requestedAt));
	}

	private RunView keepRun(WorkflowRevision workflow, UserPrincipal sender, Instant requestedAt) {
		String username = users.usernamesOf(Set.of(sender.userId())).get(sender.userId());
		if (username == null) {
			throw new IllegalStateException("The sender of the start is no user of the current tenant.");
		}
		Duration maxWait = Duration.ofMinutes(settings.integer(RunLimitSettings.MAX_WAIT_MINUTES));
		return runs.keepWaiting(workflow, StartedBy.user(username), requestedAt, requestedAt.plus(maxWait));
	}

}
