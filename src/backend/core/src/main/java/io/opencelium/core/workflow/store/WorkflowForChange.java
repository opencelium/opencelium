package io.opencelium.core.workflow.store;

import io.opencelium.core.workflow.shared.WorkflowBody;

public record WorkflowForChange(WorkflowBody body, long revision) {

}
