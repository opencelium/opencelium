package io.opencelium.execution.engine.intake;

import io.opencelium.common.workflow.OnError;
import io.opencelium.execution.authentication.RunKeptValues;
import io.opencelium.execution.node.NodeSecrets;
import io.opencelium.execution.node.PreparedNode;

record ReadyNode(PreparedNode prepared, RunKeptValues keptValues, NodeSecrets secrets, OnError onError) {

}
