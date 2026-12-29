package io.opencelium.core.workflow.store;

import java.util.Optional;

import org.springframework.stereotype.Component;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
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
		return workflows.findTriggerFactsWithAccessByKey(sender.userId(), key)
			.flatMap(stored -> require(sender, stored.rule(), needed)
				.map(level -> new WorkflowForTrigger(stored.key(), stored.name(),
						appliedSettings.timeZone(stored.timeZoneChoice()), level)));
	}

	/// Only a read trusts the session JWT alone: it stays valid after the lock or the delete of the sender.
	private Optional<AccessLevel> require(UserPrincipal sender, AccessRule rule, AccessLevel needed) {
		Optional<AccessLevel> level = access.require(sender.userId(), rule, needed);
		if (level.isPresent() && needed != AccessLevel.VIEW) {
			access.requireConfirmedSender(sender.userId(), rule);
		}
		return level;
	}

}
