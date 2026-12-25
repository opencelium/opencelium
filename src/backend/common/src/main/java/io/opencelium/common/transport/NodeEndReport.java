package io.opencelium.common.transport;

/**
 * The end of 1 node of a run. The errors of a failed node are in the report of the end of the run, with its alias.
 *
 * @param run        the run ID
 * @param alias      the alias of the node
 * @param state      the state of the node after its end
 * @param statusCode the status code of the last response of the node; {@code null} for a node without a response
 */
public record NodeEndReport(String run, String alias, NodeEndState state, Integer statusCode) {

}
