package io.opencelium.execution.node;

import java.util.List;

import io.opencelium.execution.ocel.Calculation;
import io.opencelium.execution.ocel.RunValues;
import io.opencelium.execution.script.ScriptRunner;

public final class LoopScriptAction {

	public LoopScriptAction(Calculation calculation, ScriptRunner scripts) {
		throw new UnsupportedOperationException();
	}

	public PreparedLoopScript prepare(NodeInput node) {
		throw new UnsupportedOperationException();
	}

	public LoopScriptResult execute(PreparedLoopScript loop, List<Integer> round, RunValues values) {
		throw new UnsupportedOperationException();
	}

}
