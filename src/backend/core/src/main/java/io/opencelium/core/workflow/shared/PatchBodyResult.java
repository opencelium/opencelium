package io.opencelium.core.workflow.shared;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public sealed interface PatchBodyResult {

	record Read(List<?> operations) implements PatchBodyResult {

		public Read {
			// Not List.copyOf: it refuses null, and an element of the array can be a JSON null.
			operations = Collections.unmodifiableList(new ArrayList<>(operations));
		}

		/** Only the number of operations: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "Read[operations=" + operations.size() + "]";
		}

	}

	record Refused(WorkflowError error) implements PatchBodyResult {

	}

}
