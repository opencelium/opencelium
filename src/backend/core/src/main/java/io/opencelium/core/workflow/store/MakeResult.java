package io.opencelium.core.workflow.store;

import io.opencelium.core.workflow.rules.CheckResult;
import io.opencelium.core.workflow.shared.WorkflowView;

/** The result of the make of a workflow. Core keeps nothing for each result other than {@link Made}. */
sealed interface MakeResult {

	/**
	 * Core kept the new workflow.
	 *
	 * @param workflow the read form of the new workflow for its owner
	 */
	record Made(WorkflowView workflow) implements MakeResult {

	}

	/**
	 * The workflow has an error.
	 *
	 * @param check the errors and the warnings of the workflow
	 */
	record Invalid(CheckResult check) implements MakeResult {

	}

	/** The workflow has no error, but in the form of the database it is larger than a document can be. */
	record TooLarge() implements MakeResult {

	}

	/** The owner has a workflow with the workflow name, not case-sensitive. */
	record NameInUse() implements MakeResult {

	}

}
