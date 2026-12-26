package io.opencelium.core.monitoring;

import java.util.Collections;
import java.util.Map;

/**
 * The nodes of a run in 1 write of its run record.
 *
 * @param byAlias  the nodes with their state of the moment, by their alias. The object keeps no copy, so the maker does not
 *                 change the map any more.
 * @param complete {@code true} when these are all nodes of the run, in the sequence of the workflow, so the write replaces
 *                 the stored nodes; {@code false} when the write changes only these nodes, and each other one stays as it is
 *                 stored
 */
record ChangedNodes(Map<String, RunNode> byAlias, boolean complete) {

	ChangedNodes {
		byAlias = Collections.unmodifiableMap(byAlias);
	}

}
