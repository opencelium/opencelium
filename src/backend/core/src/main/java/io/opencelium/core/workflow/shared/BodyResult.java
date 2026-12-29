package io.opencelium.core.workflow.shared;

public sealed interface BodyResult {

	record Read(WorkflowBody body) implements BodyResult {

	}

	record Refused(WorkflowError error) implements BodyResult {

	}

}
