package io.opencelium.execution.node;

import java.util.List;

public sealed interface LoopScriptResult permits LoopScriptResult.Items, IncorrectNode {

	record Items(List<?> list) implements LoopScriptResult {

	}

}
