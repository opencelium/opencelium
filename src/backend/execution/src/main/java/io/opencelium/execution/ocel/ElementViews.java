package io.opencelium.execution.ocel;

import java.util.List;
import java.util.function.Predicate;

import io.opencelium.execution.reference.WorkflowReference;

/// The values for the description of 1 element of a divided list.
public sealed interface ElementViews {

	/// 1 view for each element of the source list, in its order.
	record OfEachElement(List<RunValues> views) implements ElementViews {

		public OfEachElement {
			views = List.copyOf(views);
		}

	}

	/// The source list has no value, or its read gave a limit or a secret for the references that `unreadable` accepts.
	/// The view answers from that read and never from a second evaluation.
	record WithoutAList(RunValues view, Predicate<WorkflowReference> unreadable) implements ElementViews {

	}

}
