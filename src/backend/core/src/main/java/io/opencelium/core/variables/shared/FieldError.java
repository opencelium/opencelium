package io.opencelium.core.variables.shared;

/**
 * 1 field of the body of a request to a global variable that breaks a rule.
 *
 * @param field   the name of the field, as the body gives it
 * @param problem the rule that the field breaks
 */
public record FieldError(String field, FieldProblem problem) {

}
