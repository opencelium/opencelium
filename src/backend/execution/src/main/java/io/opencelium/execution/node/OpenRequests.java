package io.opencelium.execution.node;

import java.util.List;

/// Saves which node has an open request that is not safe to send again, so that a later process does not send it.
public interface OpenRequests {

	/// Returns only when the disk has it, so that the request goes out after that.
	void goesOut(String alias, List<Integer> round);

	/// The request has its failure, and the node sent no earlier request: it has no open request until its next one.
	void failed(String alias, List<Integer> round);

}
