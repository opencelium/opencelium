package io.opencelium.execution.node;

/// Its request is written only at the send, so each request of a divided list can have its own body.
sealed interface DivisibleNode extends FilledNode permits UnwrittenRequestNode, FilledOperationNode {

	NodeFields fields();

	DivisibleNode withBody(Object body);

}
