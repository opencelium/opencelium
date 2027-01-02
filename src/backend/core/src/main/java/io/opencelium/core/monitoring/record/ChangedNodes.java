package io.opencelium.core.monitoring.record;

import java.util.Collections;
import java.util.Map;

import io.opencelium.core.monitoring.RunNode;

/** The maker must not change the map any more: the record keeps no copy. */
record ChangedNodes(Map<String, RunNode> byAlias, boolean complete) {

	ChangedNodes {
		byAlias = Collections.unmodifiableMap(byAlias);
	}

}
