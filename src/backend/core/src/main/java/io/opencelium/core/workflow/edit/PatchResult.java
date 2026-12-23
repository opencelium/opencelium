package io.opencelium.core.workflow.edit;

import io.opencelium.core.workflow.shared.WorkflowBody;

/** The result of a JSON Patch on a workflow in memory. */
sealed interface PatchResult {

	/**
	 * Each operation was successful.
	 *
	 * @param workflow the workflow after the last operation; no rule of a workflow has examined it yet
	 */
	record Patched(WorkflowBody workflow) implements PatchResult {

	}

	/**
	 * The patch is incorrect for each workflow: it has too many operations, or an operation has a wrong form. This result
	 * comes before {@link Failed}, also when an operation before the incorrect one would fail.
	 *
	 * @param operation the index of the first incorrect operation in the patch, from 0; for a patch with too many
	 *                  operations, the index of the first one above the limit
	 */
	record Invalid(int operation) implements PatchResult {

	}

	/**
	 * Each operation has a correct form, but one does not agree with the workflow.
	 *
	 * @param operation the index of the first failed operation in the patch, from 0
	 */
	record Failed(int operation) implements PatchResult {

	}

}
