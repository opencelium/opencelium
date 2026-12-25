package io.opencelium.core.workflow.store;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;

/**
 * Finds the workflow of a run in the database. The read carries the access condition of the access control, and the access
 * control then examines the access level that the operation needs, the same as for each endpoint of the workflows. For a
 * start, the access control also examines the stored sender, the same as for a change of a workflow.
 */
@Component
final class StoredWorkflowLookup implements WorkflowLookup {

	private final WorkflowRepository workflows;

	private final ResourceAccess access;

	/**
	 * @param workflows the workflows of the current tenant
	 * @param access    the access control, which refuses an access level that is too low and a sender that the database
	 *                  does not confirm
	 */
	StoredWorkflowLookup(WorkflowRepository workflows, ResourceAccess access) {
		this.workflows = workflows;
		this.access = access;
	}

	@Override
	public Optional<WorkflowRevision> findForStart(UserPrincipal sender, String key) {
		Optional<WorkflowForRun> found = findWithLevel(sender, key, AccessLevel.EXECUTE);
		found.ifPresent(stored -> access.requireConfirmedSender(sender.userId(), stored.rule()));
		return found.map(WorkflowForRun::workflow);
	}

	@Override
	public Optional<WorkflowRevision> findForRead(UserPrincipal reader, String key) {
		return findWithLevel(reader, key, AccessLevel.VIEW).map(WorkflowForRun::workflow);
	}

	private Optional<WorkflowForRun> findWithLevel(UserPrincipal user, String key, AccessLevel needed) {
		return workflows.findForRunWithAccessByKey(user.userId(), key)
			.filter(stored -> access.require(user.userId(), stored.rule(), needed).isPresent());
	}

}
