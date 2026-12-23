package io.opencelium.core.workflow.shared;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The result of the read of the body of a request with a JSON Patch. */
public sealed interface PatchBodyResult {

	/**
	 * The body is 1 JSON array in the size limit.
	 *
	 * @param operations the elements of the array, not examined yet: an element can be any JSON value, also {@code null}
	 */
	record Read(List<?> operations) implements PatchBodyResult {

		/** The record keeps a copy of the elements that nobody can change, with their {@code null} values. */
		public Read {
			operations = Collections.unmodifiableList(new ArrayList<>(operations));
		}

		/** Only the number of operations: a value of an operation can be a credential. */
		@Override
		public String toString() {
			return "Read[operations=" + operations.size() + "]";
		}

	}

	/**
	 * Core does not read the body.
	 *
	 * @param error the error that the response gives
	 */
	record Refused(WorkflowError error) implements PatchBodyResult {

	}

}
