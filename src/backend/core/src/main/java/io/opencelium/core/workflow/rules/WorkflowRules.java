package io.opencelium.core.workflow.rules;

import io.opencelium.core.workflow.shared.WorkflowBody;

/**
 * The rules of a workflow: the fields of its body, the fields of each node by the type of the node, and the limits of
 * its draft. The examination names each error of the body, so that 1 response gives all of them: an incorrect part
 * hides no error of another part.
 */
public final class WorkflowRules {

	private WorkflowRules() {
	}

	/**
	 * @param body the body of a workflow, which can break each rule
	 * @return the errors and the warnings of the workflow; no error when the workflow keeps the rules
	 */
	public static CheckResult examine(WorkflowBody body) {
		throw new UnsupportedOperationException("The rules of a workflow are not implemented yet.");
	}

}
