package io.opencelium.core.workflow.store;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.auth.UserPrincipal;
import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.authz.ResourceAccessDeniedException;
import io.opencelium.core.workflow.WorkflowForTrigger;
import io.opencelium.core.workflow.WorkflowsByKey;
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
				.map(level -> forTrigger(stored, appliedSettings.timeZones(), level)));
	}

	@Override
	public WorkflowsByKey findByKeys(UserPrincipal sender, Collection<String> keys, AccessLevel needed) {
		List<WorkflowTriggerFacts> stored = workflows.findTriggerFactsWithAccessByKeys(sender.userId(), keys);
		Map<String, WorkflowForTrigger> found = new HashMap<>();
		forTriggers(sender, stored).forEach(workflow -> found.put(workflow.key(), workflow));
		Set<String> notFound = keys.stream()
			.filter(key -> !found.containsKey(key))
			.collect(Collectors.toUnmodifiableSet());
		Set<String> tooLow = found.values()
			.stream()
			.filter(workflow -> !workflow.access().contains(needed))
			.map(WorkflowForTrigger::key)
			.collect(Collectors.toUnmodifiableSet());
		if (!notFound.isEmpty() || !tooLow.isEmpty()) {
			return new WorkflowsByKey.Refused(notFound, tooLow);
		}
		if (needed != AccessLevel.VIEW) {
			strictestRuleOf(sender, stored).ifPresent(rule -> requireActiveSender(sender, rule));
		}
		return new WorkflowsByKey.Permitted(found);
	}

	@Override
	public List<WorkflowForTrigger> findListed(UserPrincipal reader) {
		return forTriggers(reader, workflows.findListedTriggerFacts(reader.userId()));
	}

	@Override
	public List<WorkflowForTrigger> findAll(UserPrincipal reader) {
		return forTriggers(reader, workflows.findTriggerFactsWithAccess(reader.userId()));
	}

	private List<WorkflowForTrigger> forTriggers(UserPrincipal reader, List<WorkflowTriggerFacts> found) {
		Function<@Nullable String, String> timeZones = appliedSettings.timeZones();
		return found.stream()
			.flatMap(stored -> access.levelOf(reader.userId(), stored.rule())
				.map(level -> forTrigger(stored, timeZones, level))
				.stream())
			.toList();
	}

	private static WorkflowForTrigger forTrigger(WorkflowTriggerFacts stored,
			Function<@Nullable String, String> timeZones, AccessLevel level) {
		return new WorkflowForTrigger(stored.key(), stored.name(), timeZones.apply(stored.timeZoneChoice()), level);
	}

	/// Only a read trusts the session JWT alone: it stays valid after the lock or the delete of the sender.
	private Optional<AccessLevel> require(UserPrincipal sender, AccessRule rule, AccessLevel needed) {
		Optional<AccessLevel> level = access.require(sender.userId(), rule, needed);
		if (level.isPresent() && needed != AccessLevel.VIEW) {
			requireActiveSender(sender, rule);
		}
		return level;
	}

	/// A workflow of another owner first: only for such a one, the access control also examines the stored role of a
	/// tenant admin. Thus 1 examination of the sender is sufficient for all workflows.
	private static Optional<AccessRule> strictestRuleOf(UserPrincipal sender, List<WorkflowTriggerFacts> stored) {
		return stored.stream()
			.map(WorkflowTriggerFacts::rule)
			.min(Comparator.comparing(rule -> rule.owner().equals(sender.userId())));
	}

	/// In this order: a deleted sender also counts as locked, and it must get the answer to an invalid token.
	private void requireActiveSender(UserPrincipal sender, AccessRule rule) {
		access.requireConfirmedSender(sender.userId(), rule);
		if (access.isSenderLocked(sender.userId())) {
			throw new ResourceAccessDeniedException();
		}
	}

}
