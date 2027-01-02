package io.opencelium.core.workflow.store;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import io.opencelium.common.transport.RunSettings;
import io.opencelium.core.workflow.WorkflowForStart;
import io.opencelium.core.workflow.WorkflowRevision;
import io.opencelium.core.workflow.WorkflowsForRuns;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.settings.AppliedSettingsService;
import io.opencelium.core.workflow.shared.AppliedSettings;
import io.opencelium.core.workflow.shared.SecondStart;

@Component
final class StoredWorkflowsForRuns implements WorkflowsForRuns {

	private final WorkflowRepository workflows;

	private final AppliedSettingsService appliedSettings;

	StoredWorkflowsForRuns(WorkflowRepository workflows, AppliedSettingsService appliedSettings) {
		this.workflows = workflows;
		this.appliedSettings = appliedSettings;
	}

	@Override
	public Optional<WorkflowForStart> findLastVersion(String key) {
		return workflows.findByKeyWithoutAccessLevel(key).map(this::forStart);
	}

	@Override
	public Optional<WorkflowRevision> findRevision(String key) {
		return workflows.findRevisionWithoutAccessLevel(key);
	}

	@Override
	public Set<String> findWithOnlyOneOpenRun(Set<String> keys) {
		Map<String, SecondStart> choices = workflows.findSecondStarts(keys);
		return keys.stream()
			.filter(key -> appliedSettings.secondStart(choices.get(key)).permitsOnlyOneOpenRun())
			.collect(Collectors.toUnmodifiableSet());
	}

	@Override
	public boolean permitsOnlyOneRun(String key) {
		return appliedSettings.secondStart(workflows.findSecondStarts(Set.of(key)).get(key)).permitsOnlyOneRun();
	}

	/**
	 * All parts must come from the same read: a save or a move at the same time must not mix the nodes of 1 version
	 * with the owner or the revision number of another one.
	 */
	private WorkflowForStart forStart(WorkflowDocument stored) {
		Map<String, Object> nodes = stored.draft().toNodes();
		return new WorkflowForStart(new WorkflowRevision(stored.id(), stored.name(), stored.revision()), stored.owner(),
				WorkflowRules.connectorUsesOf(nodes), WorkflowRules.globalVariableReferencesOf(nodes),
				WorkflowRules.openPlacesOf(nodes), nodes, WorkflowRules.orderOf(nodes, stored.draft().toOrder()),
				settingsOf(stored));
	}

	private RunSettings settingsOf(WorkflowDocument stored) {
		AppliedSettings applied = appliedSettings.applied(stored.settings().toSettings(),
				appliedSettings.adminSettings());
		return new RunSettings(applied.timeZone(), applied.maxDurationSeconds(), applied.fullLog().enabled());
	}

}
