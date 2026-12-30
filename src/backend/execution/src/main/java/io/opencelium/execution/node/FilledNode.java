package io.opencelium.execution.node;

import java.util.List;

import org.jspecify.annotations.Nullable;

public sealed interface FilledNode extends NodeFillResult
		permits FilledRequestNode, SecretRequestNode, FilledOperationNode {

	String alias();

	String path();

	List<Integer> round();

	FilledRequest filledRequest();

	@Nullable NodeRetry retry();

}
