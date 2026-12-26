package io.opencelium.execution.engine.intake;

import io.opencelium.execution.node.PreparedScriptNode;
import io.opencelium.execution.node.ScriptNodeAction;

/**
 * 1 script node of a run with everything that its execution needs besides the values of the run.
 *
 * @param prepared the node after its preparation
 * @param action   executes the node with the scripts that the run prepared
 */
record ReadyScript(PreparedScriptNode prepared, ScriptNodeAction action) {

}
