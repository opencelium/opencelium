package io.opencelium.common.transport;

import org.jspecify.annotations.Nullable;

public record NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode, IfBranch branch,
		CurrentRounds rounds, int repeats, @Nullable RequestCounts requests) {

	public NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode, IfBranch branch,
			CurrentRounds rounds, int repeats) {
		this(run, alias, state, statusCode, branch, rounds, repeats, null);
	}

	public NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode, IfBranch branch,
			CurrentRounds rounds) {
		this(run, alias, state, statusCode, branch, rounds, 0);
	}

}
