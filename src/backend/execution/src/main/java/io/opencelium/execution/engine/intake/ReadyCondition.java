package io.opencelium.execution.engine.intake;

import java.util.List;

import io.opencelium.execution.node.ConditionScriptAction;
import io.opencelium.execution.node.PreparedConditionScript;
import io.opencelium.execution.ocel.PreparedExpression;
import io.opencelium.execution.reference.WorkflowReference;

/** The condition of 1 IF of a run after its preparation. */
sealed interface ReadyCondition {

	/** @return each reference of the condition, for the list of the readers */
	List<WorkflowReference> references();

	/**
	 * A condition that is an expression.
	 *
	 * @param expression the expression, which each calculation uses without a second read of its text
	 * @param path       the JSON Pointer of the condition in the body of the workflow, for an error
	 */
	record OfExpression(PreparedExpression expression, String path) implements ReadyCondition {

		@Override
		public List<WorkflowReference> references() {
			return expression.references();
		}

	}

	/**
	 * A condition that is a script.
	 *
	 * @param prepared the script after its preparation
	 * @param action   gets the truth value from the script that the run prepared
	 */
	record OfScript(PreparedConditionScript prepared, ConditionScriptAction action) implements ReadyCondition {

		@Override
		public List<WorkflowReference> references() {
			return prepared.references();
		}

	}

}
