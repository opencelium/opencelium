package io.opencelium.execution.engine.intake;

import java.util.List;

import io.opencelium.execution.node.ConditionScriptAction;
import io.opencelium.execution.node.PreparedConditionScript;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.reference.WorkflowReference;

sealed interface ReadyCondition {

	List<WorkflowReference> references();

	record OfExpression(PreparedExpression expression, String path) implements ReadyCondition {

		@Override
		public List<WorkflowReference> references() {
			return expression.references();
		}

	}

	record OfScript(PreparedConditionScript prepared, ConditionScriptAction action) implements ReadyCondition {

		@Override
		public List<WorkflowReference> references() {
			return prepared.references();
		}

	}

}
