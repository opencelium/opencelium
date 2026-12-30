package io.opencelium.core.trigger.shared;

import java.util.List;

import org.junit.jupiter.api.Test;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.workflow.WorkflowForTrigger;

import static org.assertj.core.api.Assertions.assertThat;

class TriggerListTest {

	@Test
	void byKeyGivesTheLaterWorkflowWhenTheDatabaseGives1WorkflowTwice() {
		WorkflowForTrigger before = workflow("4d1e90", "Tickets");
		WorkflowForTrigger after = workflow("4d1e90", "Tickets of the night");
		WorkflowForTrigger other = workflow("7c20e1", "Hosts");

		assertThat(TriggerList.byKey(List.of(before, other, after))).hasSize(2)
			.containsEntry("4d1e90", after)
			.containsEntry("7c20e1", other);
	}

	private static WorkflowForTrigger workflow(String key, String name) {
		return new WorkflowForTrigger(key, name, "Europe/Berlin", AccessLevel.VIEW);
	}

}
