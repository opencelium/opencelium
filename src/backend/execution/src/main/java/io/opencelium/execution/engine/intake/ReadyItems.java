package io.opencelium.execution.engine.intake;

import java.util.List;

import io.opencelium.execution.node.LoopScriptAction;
import io.opencelium.execution.node.PreparedLoopScript;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.reference.WorkflowReference;

sealed interface ReadyItems {

	List<WorkflowReference> references();

	int concurrency();

	record OfExpression(PreparedExpression expression, String path, int concurrency) implements ReadyItems {

		@Override
		public List<WorkflowReference> references() {
			return expression.references();
		}

	}

	record OfScript(PreparedLoopScript prepared, LoopScriptAction action, int concurrency) implements ReadyItems {

		@Override
		public List<WorkflowReference> references() {
			return prepared.references();
		}

	}

}
