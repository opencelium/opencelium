package io.opencelium.execution.node;

import java.util.List;

import org.jspecify.annotations.Nullable;

/// Saves the open requests of a node, so that a later process continues it and does not send a request that is not safe
/// to send again.
public interface OpenRequests {

	/// Returns only when the disk has it, so that the request goes out after that. `false` when the disk refused it: the
	/// request then must not go out.
	///
	/// @param request `null` for a node with a divided list, and after an earlier page of a list
	boolean goesOut(String alias, List<Integer> round, @Nullable FilledRequest request);

	/// The request has its failure, and no earlier page of a list went out: it has no open request until its next one.
	void failed(String alias, List<Integer> round);

	NodeProgress progressOf(String alias, List<Integer> round);

	/// The text that [#calculated] saved for a node that did not end, `null` without one. It can be large, so only the
	/// fill may hold it.
	@Nullable String calculatedValuesOf(String alias, List<Integer> round);

	/// The values that the next process must not calculate again. They have no secret.
	///
	/// @param requests `null` for a node without a divided list
	void calculated(String alias, List<Integer> round, String values, @Nullable Integer requests);

	/// With `noneIsOpen`, the node has no open request until its next one.
	void tried(String alias, List<Integer> round, NodeProgress.Tries tries, boolean noneIsOpen);

	/// The request `number` of a divided list ended, so none is open until the next one.
	void requestEnded(String alias, List<Integer> round, int number, NodeProgress.Requests requests, int repeats);

}
