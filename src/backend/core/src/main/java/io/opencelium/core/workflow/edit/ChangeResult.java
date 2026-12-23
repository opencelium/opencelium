package io.opencelium.core.workflow.edit;

import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowError;
import io.opencelium.core.workflow.shared.WorkflowView;

/** The result of a change of a workflow. Core keeps nothing for each result other than {@link Changed}. */
sealed interface ChangeResult {

	/**
	 * Core kept the change.
	 *
	 * @param workflow the read form of the changed workflow for the sender, with the next revision number
	 */
	record Changed(WorkflowView workflow) implements ChangeResult {

	}

	/**
	 * The changed workflow has an error.
	 *
	 * @param check the errors and the warnings of the changed workflow
	 */
	record Invalid(CheckResponse check) implements ChangeResult {

	}

	/**
	 * The request breaks a condition that has its own error, for example an old revision number, a body that core cannot
	 * read or a name in use.
	 *
	 * @param error the error that the response gives
	 */
	record Refused(WorkflowError error) implements ChangeResult {

	}

}
