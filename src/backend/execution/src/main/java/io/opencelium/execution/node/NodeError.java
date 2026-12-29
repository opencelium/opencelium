package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.ocel.MissingReason;

public record NodeError(String alias, List<Integer> round, String path, NodeErrorCode code, MissingReason reason,
		Integer position, Integer line, String error, String message) {

	public NodeError {
		round = List.copyOf(round);
	}

	public NodeError(String alias, List<Integer> round, String path, NodeErrorCode code, MissingReason reason,
			Integer position, String message) {
		this(alias, round, path, code, reason, position, null, null, message);
	}

	public NodeError(String alias, String path, NodeErrorCode code, String message) {
		this(alias, List.of(), path, code, null, null, message);
	}

}
