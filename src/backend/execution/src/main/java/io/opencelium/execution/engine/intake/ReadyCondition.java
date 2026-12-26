package io.opencelium.execution.engine.intake;

import io.opencelium.execution.ocel.PreparedExpression;

/**
 * The condition of 1 IF of a run after its preparation.
 *
 * @param expression the expression, which each calculation uses without a second read of its text
 * @param path       the JSON Pointer of the condition in the body of the workflow, for an error
 */
record ReadyCondition(PreparedExpression expression, String path) {

}
