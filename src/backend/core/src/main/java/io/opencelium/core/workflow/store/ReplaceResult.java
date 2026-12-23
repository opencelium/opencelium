package io.opencelium.core.workflow.store;

import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowView;

/**
 * The result of the replace of a stored workflow with a revision number. Core keeps nothing for each result other than
 * {@link Replaced}.
 */
public sealed interface ReplaceResult {

	/**
	 * Core kept the new workflow in place of the stored one.
	 *
	 * @param workflow the read form of the workflow for the sender, with the next revision number
	 */
	record Replaced(WorkflowView workflow) implements ReplaceResult {

	}

	/**
	 * The new workflow has an error.
	 *
	 * @param check the errors and the warnings of the new workflow
	 */
	record Invalid(CheckResponse check) implements ReplaceResult {

	}

	/** The new workflow has no error, but in the form of the database it is larger than a document can be. */
	record TooLarge() implements ReplaceResult {

	}

	/** The owner of the workflow has another workflow with the new workflow name, not case-sensitive. */
	record NameInUse() implements ReplaceResult {

	}

	/** No workflow of the current tenant has the key now, or the sender has no access to it any more. */
	record NotFound() implements ReplaceResult {

	}

	/**
	 * The stored revision number is not the one that the caller read: another write changed the workflow. Or the workflow
	 * got a new owner after the examination, which keeps the revision number: core examined the change for the old owner.
	 */
	record RevisionMismatch() implements ReplaceResult {

	}

}
