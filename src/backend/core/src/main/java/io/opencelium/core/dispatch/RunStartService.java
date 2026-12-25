package io.opencelium.core.dispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;
import org.springframework.stereotype.Service;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.transport.JobMessageTransport;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.monitoring.RunError;
import io.opencelium.core.monitoring.RunService;
import io.opencelium.core.monitoring.RunView;
import io.opencelium.core.monitoring.StartedBy;
import io.opencelium.core.proxy.EffectiveProxyService;
import io.opencelium.core.secrets.run.JobMessageTooLargeException;
import io.opencelium.core.secrets.run.SecretNotReadableException;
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
 * <p>
 * Without an error, the start makes the job message first, then the run record, and then it gives the job message to the
 * transport. So a job message that core cannot make leaves no waiting run behind, and the engine never reports on a run
 * that core does not know. A run is failed when its data is too large for a job message, and when core cannot read or
 * decrypt a secret of the run. A run that must use the global proxy for a {@code request} node waits, and the transport
 * gets nothing.
 */
@Service
public class RunStartService {

	private static final Log log = LogFactory.getLog(RunStartService.class);

	private static final String NODE_TYPE = "type";

	/**
	 * It names no connector, because each OpenCelium user who can read the run record sees it. For the operator, the log has
	 * a warning with the run ID and the connector key.
	 */
	private static final RunError DATA_NOT_READABLE = new RunError("data-not-readable",
			"Core cannot read or decrypt a secret of the run.");

	private final WorkflowLookup workflows;

	private final RunChecks checks;

	private final UsernameLookup users;

	private final SettingReader settings;

	private final RunJobMessages jobMessages;

	private final EffectiveProxyService proxies;

	private final RunService runs;

	private final JobMessageTransport transport;

	private final Clock clock;

	RunStartService(WorkflowLookup workflows, RunChecks checks, UsernameLookup users, SettingReader settings,
			RunJobMessages jobMessages, EffectiveProxyService proxies, RunService runs, JobMessageTransport transport,
			Clock clock) {
		this.workflows = workflows;
		this.checks = checks;
		this.users = users;
		this.settings = settings;
		this.jobMessages = jobMessages;
		this.proxies = proxies;
		this.runs = runs;
		this.transport = transport;
		this.clock = clock;
	}

	/**
	 * Starts a workflow of the current tenant for an OpenCelium user with the access level {@link AccessLevel#EXECUTE} or a
	 * higher one on it. The sender needs no role and no access level on the resources that the nodes use.
	 * <p>
	 * The result is the run record from before the transport got the job message, so a run without an error in the checks
	 * always waits. The engine can refuse the job message or the workflow a moment later, and only a read of the run record
	 * shows it. An engine behind a broker refuses them after the end of the start, so a start gives the same result for
	 * each transport.
	 *
	 * @param sender the OpenCelium user who starts the workflow
	 * @param key    the workflow key
	 * @return the run record of the new run, which waits, or which is failed with its errors; nothing when no
	 *         workflow of the current tenant has the key and when the sender has no access to it, so that the caller cannot
	 *         tell the 2 cases apart. Core keeps no run record then. After an exception, it keeps one only when the
	 *         transport failed.
	 * @throws org.springframework.security.access.AccessDeniedException when the access level of the sender on the workflow
	 *                                                                   is below {@link AccessLevel#EXECUTE}, and for a
	 *                                                                   sender that lost the role {@code ADMIN} or is
	 *                                                                   locked, as {@link WorkflowLookup#findForStart}
	 *                                                                   says
	 * @throws org.springframework.security.core.AuthenticationException when the sender has a sufficient access level and
	 *                                                                   was deleted after its login
	 * @throws IllegalStateException                                     when a stored value of the workflow, a stored ACL
	 *                                                                   entry of the workflow or of a connector, the stored
	 *                                                                   proxy of a connector, an item of an invoker or the
	 *                                                                   value of a setting is unreadable, also the one with
	 *                                                                   the global proxy
	 */
	public Optional<RunView> start(UserPrincipal sender, String key) {
		// The precision of a stored run record, so that the job message has the same latest start time.
		Instant requestedAt = clock.instant().truncatedTo(ChronoUnit.MILLIS);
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
		String run = runs.newRunId();
		RunCheckResult checked = checks.check(workflow);
		if (!checked.errors().isEmpty()) {
			return runs.keepFailed(run, workflow.workflow(), startedBy, requestedAt, startBefore, checked.errors());
		}
		byte[] jobMessage;
		try {
			jobMessage = jobMessages.make(run, workflow, checked.connectors(), startedBy, startBefore);
		}
		catch (JobMessageTooLargeException tooLarge) {
			return runs.keepFailed(run, workflow.workflow(), startedBy, requestedAt, startBefore,
					List.of(RunChecks.DATA_TOO_LARGE));
		}
		catch (SecretNotReadableException notReadable) {
			return runs.keepFailed(run, workflow.workflow(), startedBy, requestedAt, startBefore,
					List.of(DATA_NOT_READABLE));
		}
		boolean needsTheGlobalProxy = needsTheGlobalProxy(workflow);
		RunView waiting = runs.keepWaiting(run, workflow.workflow(), startedBy, requestedAt, startBefore);
		if (needsTheGlobalProxy) {
			log.info("The run " + run + " waits until its latest start time and sends nothing: its workflow has a request"
					+ " node, the tenant has a global proxy, and the engine cannot use this proxy for such a node yet.");
			return waiting;
		}
		transport.send(jobMessage);
		return waiting;
	}

	/**
	 * Tells if a {@code request} node of the workflow must use the global proxy of the current tenant. The job message has
	 * no global proxy, so the engine would send this node directly to its host, past the proxy that the tenant admin set.
	 * Core gives such a run to no engine. This check goes away when the engine sends a {@code request} node through the
	 * global proxy.
	 * <p>
	 * The no-proxy hosts make no difference: the host of a node can be a value of the run, so core does not know it before
	 * the run. The check reads no proxy password.
	 */
	private boolean needsTheGlobalProxy(WorkflowForStart workflow) {
		return workflow.nodes().values().stream().anyMatch(RunStartService::isRequestNode)
				&& proxies.readGlobalProxy().isPresent();
	}

	private static boolean isRequestNode(Object node) {
		return node instanceof Map<?, ?> fields && fields.get(NODE_TYPE) instanceof String type
				&& NodeType.of(type).filter(NodeType.REQUEST::equals).isPresent();
	}

}
