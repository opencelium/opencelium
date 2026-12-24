package io.opencelium.core.workflow.store;

import io.opencelium.core.workflow.shared.WorkflowBody;

/**
 * A stored workflow before a change of some of its parts.
 *
 * @param body     the name, the description, the settings and the draft as the read form of the workflow gives them, also
 *                 a description that is {@code null} and settings without a choice
 * @param revision the revision number of the workflow with these fields
 */
public record WorkflowForChange(WorkflowBody body, long revision) {

}
