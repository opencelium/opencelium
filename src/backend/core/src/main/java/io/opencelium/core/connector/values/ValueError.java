package io.opencelium.core.connector.values;

/**
 * 1 item that breaks a value rule.
 *
 * @param item    the item name, as the invoker or the body gives it
 * @param problem the rule that the item breaks
 */
public record ValueError(String item, ValueProblem problem) {

}
