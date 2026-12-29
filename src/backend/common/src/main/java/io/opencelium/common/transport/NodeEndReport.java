package io.opencelium.common.transport;

public record NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode, IfBranch branch,
		CurrentRounds rounds) {

}
