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

/**
 * Reads the workflow of a run from the database at the turn of the run. It reads the whole workflow in 1 read, so its owner,
 * its revision number, its nodes and the choices of its settings always belong together. The applied settings come from
 * these choices and from the admin settings of the moment, the same as at a read of the workflow. The questions for the
 * second start come at the start and before the turn, so each one is a read of its own, with only this choice.
 */
@Component
final class StoredWorkflowsForRuns implements WorkflowsForRuns {

	private final WorkflowRepository workflows;

	private final AppliedSettingsService appliedSettings;

	/**
	 * @param workflows       the workflows of the current tenant
	 * @param appliedSettings the calculation of the settings that a run uses
	 */
	StoredWorkflowsForRuns(WorkflowRepository workflows, AppliedSettingsService appliedSettings) {
		this.workflows = workflows;
		this.appliedSettings = appliedSettings;
	}

	@Override
	public Optional<WorkflowForStart> findLastVersion(String key) {
		return workflows.findByKeyWithoutAccessLevel(key).map(this::forStart);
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
