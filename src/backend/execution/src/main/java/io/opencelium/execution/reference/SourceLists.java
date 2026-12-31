package io.opencelium.execution.reference;

import java.util.List;
import java.util.Optional;

import io.opencelium.common.workflow.OrderEntry;

public final class SourceLists {

	private SourceLists() {
	}

	/// The order can be incorrect, because the check of a workflow names each of its errors.
	public static SourceLists of(List<OrderEntry> order) {
		throw new UnsupportedOperationException();
	}

	/// Empty for a reference without a source list. 2 references have the same source list when the results are equal.
	public Optional<SourceList> sourceListOf(String reader, WorkflowReference reference) {
		throw new UnsupportedOperationException();
	}

}
