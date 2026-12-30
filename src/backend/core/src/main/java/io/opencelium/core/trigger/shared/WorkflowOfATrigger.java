package io.opencelium.core.trigger.shared;

import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.workflow.WorkflowForTrigger;

@Schema(name = "TriggerWorkflow", description = "The workflow that a schedule or a webhook starts.")
public record WorkflowOfATrigger(@Schema(description = "The workflow key.") String key,
		@Schema(description = "The workflow name.") String name) {

	public static WorkflowOfATrigger of(WorkflowForTrigger workflow) {
		return new WorkflowOfATrigger(workflow.key(), workflow.name());
	}

	/// Without the name: a log line can show the text of a record.
	@Override
	public String toString() {
		return "WorkflowOfATrigger[key=" + key + "]";
	}

}
