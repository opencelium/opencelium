package io.opencelium.core.workflow.store;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;

/**
 * Finds the workflow of a run in the database. The read carries the access condition of the access control, and the access
 * control then examines the access level that the operation needs, the same as for each endpoint of the workflows. For a
 * start and for a stop, the access control also examines the stored sender, the same as for a change of a workflow. Each
 * operation leaves the nodes in the database.
 */
@Component
final class StoredWorkflowLookup implements WorkflowLookup {

	private final WorkflowRepository workflows;

	private final ResourceAccess access;

	/**
	 * @param workflows the workflows of the current tenant
	 * @param access    the access control, which refuses an access level that is too low and a sender that the database does
	 *                  not confirm
	 */
	StoredWorkflowLookup(WorkflowRepository workflows, ResourceAccess access) {
		this.workflows = workflows;
		this.access = access;
	}

	@Override
	public Optional<WorkflowRevision> findForStart(UserPrincipal sender, String key) {
		return findToExecute(sender, key);
	}

	@Override
	public Optional<WorkflowRevision> findForStop(UserPrincipal sender, String key) {
		return findToExecute(sender, key);
	}

	@Override
	public Optional<WorkflowRevision> findForRead(UserPrincipal reader, String key) {
		return workflows.findForRunWithAccessByKey(reader.userId(), key)
			.filter(stored -> access.require(reader.userId(), stored.rule(), AccessLevel.VIEW).isPresent())
			.map(WorkflowForRun::workflow);
	}

	private Optional<WorkflowRevision> findToExecute(UserPrincipal sender, String key) {
		return workflows.findForRunWithAccessByKey(sender.userId(), key)
			.filter(stored -> canExecute(sender, stored.rule()))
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

}
