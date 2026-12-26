package io.opencelium.execution.engine.intake;

import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.node.PreparedNode;

/**
 * 1 node of a run with everything that its action needs besides the values of the run.
 *
 * @param prepared   the node after its preparation
 * @param keptValues the kept values of the run for the connector of the node; {@code null} for a {@code request} node,
 *                   which has no connector
 * @param secrets    decrypts the protected values of the connector and the proxy password for each request
 */
record ReadyNode(PreparedNode prepared, RunKeptValues keptValues, NodeSecrets secrets) {

}
