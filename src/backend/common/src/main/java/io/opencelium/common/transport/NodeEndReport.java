package io.opencelium.common.transport;

/**
 * The end of 1 node of a run. The errors of a failed node are in the report of the end of the run, with its alias.
 *
 * @param run             the run ID
 * @param alias           the alias of the node
 * @param state           the state of the node after its end
 * @param statusCode      the status code of the last response of the node; {@code null} for a node without a response
 * @param branch          the branch that the condition of an IF selected; {@code null} for an IF whose condition failed or
 *                        was stopped, and for each other node
 * @param acceptedFailure {@code true} for a failed node whose failure does not stop the run. Its error comes after all other
 *                        errors of the run.
 */
public record NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode, IfBranch branch,
		boolean acceptedFailure) {

	/** The end of a node that selects no branch and has no accepted failure. The parameters are the ones of the record. */
	public NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode) {
		this(run, alias, state, statusCode, null, false);
	}

}
