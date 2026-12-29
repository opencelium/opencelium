package io.opencelium.core.workflow.edit;

import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.shared.WorkflowView;

sealed interface ChangeResult {

	record Changed(WorkflowView workflow) implements ChangeResult {

	}

	record Invalid(CheckResponse check) implements ChangeResult {

	}

	record Refused(WorkflowError error) implements ChangeResult {

	}

	record OperationRefused(WorkflowError error, int operation) implements ChangeResult {

	}

}
