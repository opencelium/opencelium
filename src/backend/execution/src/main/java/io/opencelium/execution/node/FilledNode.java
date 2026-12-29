package io.opencelium.execution.node;

import java.util.List;

public sealed interface FilledNode extends NodeFillResult
		permits FilledRequestNode, SecretRequestNode, FilledOperationNode {

	String alias();

	String path();

	List<Integer> round();

}
