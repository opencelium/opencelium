package io.opencelium.core.workflow.edit;

import io.opencelium.core.workflow.shared.WorkflowBody;

sealed interface PatchResult {

	record Patched(WorkflowBody workflow) implements PatchResult {

	}

	record Invalid(int operation) implements PatchResult {

	}

	record Failed(int operation) implements PatchResult {

	}

}
