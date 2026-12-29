package io.opencelium.core.workflow.store;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.workflow.WorkflowLookup;
import io.opencelium.core.workflow.WorkflowRevision;

@Component
final class StoredWorkflowLookup implements WorkflowLookup {

	private final WorkflowRepository workflows;

	private final ResourceAccess access;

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

	private boolean canExecute(UserPrincipal sender, AccessRule rule) {
		if (access.require(sender.userId(), rule, AccessLevel.EXECUTE).isEmpty()) {
			return false;
		}
		access.requireConfirmedSender(sender.userId(), rule);
		return true;
	}

}
