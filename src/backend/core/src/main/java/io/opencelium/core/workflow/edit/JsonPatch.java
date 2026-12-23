package io.opencelium.core.workflow.edit;

import java.util.List;

import io.opencelium.core.workflow.shared.WorkflowBody;

/**
 * Applies a JSON Patch (RFC 6902) to a workflow in memory. A patch has the operations {@code add}, {@code remove},
 * {@code replace}, {@code move} and {@code test}, on the name, the description and the draft of the workflow.
 */
final class JsonPatch {

	private JsonPatch() {
	}

	/**
	 * Applies each operation of a patch in the order of the patch, or none. The examination of the form of the full patch
	 * comes first: the number of its operations, and then each operation. Only a patch without an incorrect operation is
	 * applied.
	 *
	 * @param operations the elements of the patch as the JSON reader of a workflow gives them, not examined yet
	 * @param workflow   the workflow before the patch; it does not change
	 * @return the workflow after the patch; for a patch with an incorrect operation, the first incorrect one, or else the
	 *         first operation that fails
	 */
	static PatchResult apply(List<?> operations, WorkflowBody workflow) {
		throw new UnsupportedOperationException();
	}

}
