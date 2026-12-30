package io.opencelium.common.transport;

public record NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode, IfBranch branch,
		CurrentRounds rounds, int repeats) {

	public NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode, IfBranch branch,
			CurrentRounds rounds) {
		this(run, alias, state, statusCode, branch, rounds, 0);
	}

}
