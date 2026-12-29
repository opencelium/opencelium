package io.opencelium.execution.engine.intake;

import io.opencelium.execution.node.PreparedScriptNode;
import io.opencelium.execution.node.ScriptNodeAction;

record ReadyScript(PreparedScriptNode prepared, ScriptNodeAction action) {

}
