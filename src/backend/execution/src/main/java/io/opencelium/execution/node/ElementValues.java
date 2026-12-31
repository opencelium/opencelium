package io.opencelium.execution.node;

import java.util.List;
import java.util.Optional;

import io.opencelium.execution.ocel.RunValues;

public interface ElementValues {

	/// 1 view for each element of the source list, in its order. Empty when the source list has no value: the node then
	/// fills the element form 1 time with its own values, only to find the errors, and runs no script of it. Without an
	/// error, its list is empty.
	Optional<List<RunValues>> views();

}
