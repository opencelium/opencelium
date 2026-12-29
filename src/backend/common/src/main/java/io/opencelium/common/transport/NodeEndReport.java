package io.opencelium.common.transport;

public record NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode, IfBranch branch,
		boolean acceptedFailure) {

	public NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode) {
		this(run, alias, state, statusCode, null, false);
	}

}
