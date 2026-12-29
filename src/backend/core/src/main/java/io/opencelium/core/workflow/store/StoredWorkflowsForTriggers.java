package io.opencelium.core.workflow.store;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.workflow.WorkflowForTrigger;
import io.opencelium.core.workflow.WorkflowsForTriggers;
import io.opencelium.core.workflow.settings.AppliedSettingsService;

@Component
final class StoredWorkflowsForTriggers implements WorkflowsForTriggers {

	private final WorkflowRepository workflows;

	private final ResourceAccess access;

	private final AppliedSettingsService appliedSettings;

	StoredWorkflowsForTriggers(WorkflowRepository workflows, ResourceAccess access,
			AppliedSettingsService appliedSettings) {
		this.workflows = workflows;
		this.access = access;
		this.appliedSettings = appliedSettings;
	}

	@Override
	public Optional<WorkflowForTrigger> find(UserPrincipal sender, String key, AccessLevel needed) {
		return workflows.findTimeZoneWithAccessByKey(sender.userId(), key)
			.filter(stored -> access.require(sender.userId(), stored.rule(), needed).isPresent())
			.map(stored -> new WorkflowForTrigger(stored.key(), appliedSettings.timeZone(stored.choice())));
	}

}
