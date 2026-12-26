package io.opencelium.core.workflow.store;

import java.util.Map;
import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.common.transport.RunSettings;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.StoredAclMapping;
import io.opencelium.core.workflow.WorkflowForStart;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.settings.AppliedSettingsService;
import io.opencelium.core.workflow.shared.AppliedSettings;

/**
 * Finds the workflow of a run in the database. The read carries the access condition of the access control, and the access
 * control then examines the access level that the operation needs, the same as for each endpoint of the workflows. For a
 * start and for a stop, the access control also examines the stored sender, the same as for a change of a workflow. A
 * start reads the whole workflow in 1 read, so its owner, its revision number, its nodes and the choices of its settings
 * always belong together. The applied settings come from these choices and from the admin settings of the moment, the same
 * as at a read of the workflow. A stop of a run and a read of a run record leave the nodes in the database.
 */
@Component
final class StoredWorkflowLookup implements WorkflowLookup {

	private final WorkflowRepository workflows;

	private final ResourceAccess access;

	private final AppliedSettingsService appliedSettings;

	/**
	 * @param workflows       the workflows of the current tenant
	 * @param access          the access control, which refuses an access level that is too low and a sender that the
	 *                        database does not confirm
	 * @param appliedSettings the calculation of the settings that a run uses
	 */
	StoredWorkflowLookup(WorkflowRepository workflows, ResourceAccess access, AppliedSettingsService appliedSettings) {
		this.workflows = workflows;
		this.access = access;
		this.appliedSettings = appliedSettings;
	}

	@Override
	public Optional<WorkflowForStart> findForStart(UserPrincipal sender, String key) {
		return workflows.findWithAccessByKey(sender.userId(), key)
			.filter(stored -> canExecute(sender, ruleOf(stored)))
			.map(this::forStart);
	}

	@Override
	public Optional<WorkflowRevision> findForStop(UserPrincipal sender, String key) {
		return workflows.findForRunWithAccessByKey(sender.userId(), key)
			.filter(stored -> canExecute(sender, stored.rule()))
			.map(WorkflowForRun::workflow);
	}

	@Override
	public Optional<WorkflowRevision> findForRead(UserPrincipal reader, String key) {
		return workflows.findForRunWithAccessByKey(reader.userId(), key)
			.filter(stored -> access.require(reader.userId(), stored.rule(), AccessLevel.VIEW).isPresent())
			.map(WorkflowForRun::workflow);
	}

	/**
	 * The rule for the sender of a start and of a stop. The access control refuses an access level that is too low, and a
	 * sender that the database does not confirm.
	 *
	 * @return {@code false} when the sender has no access to the workflow
	 */
	private boolean canExecute(UserPrincipal sender, AccessRule rule) {
		if (access.require(sender.userId(), rule, AccessLevel.EXECUTE).isEmpty()) {
			return false;
		}
		access.requireConfirmedSender(sender.userId(), rule);
		return true;
	}

	private static AccessRule ruleOf(WorkflowDocument stored) {
		return StoredAclMapping.toRule(stored.owner(), stored.acl());
	}

	private WorkflowForStart forStart(WorkflowDocument stored) {
		Map<String, Object> nodes = stored.draft().toNodes();
		return new WorkflowForStart(new WorkflowRevision(stored.id(), stored.name(), stored.revision()), stored.owner(),
				WorkflowRules.connectorUsesOf(nodes), WorkflowRules.globalVariableReferencesOf(nodes), nodes,
				WorkflowRules.orderOf(nodes, stored.draft().toOrder()), settingsOf(stored));
	}

	private RunSettings settingsOf(WorkflowDocument stored) {
		AppliedSettings applied = appliedSettings.applied(stored.settings().toSettings(),
				appliedSettings.adminSettings());
		return new RunSettings(applied.timeZone(), applied.maxDurationSeconds(), applied.fullLog().enabled());
	}

}
