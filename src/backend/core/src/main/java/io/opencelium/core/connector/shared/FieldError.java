package io.opencelium.core.connector.shared;

/**
 * 1 field of the body of a make or of a change that breaks a rule of the body table.
 *
 * @param field   the name of the field, as the body gives it
 * @param problem the rule that the field breaks
 */
public record FieldError(String field, FieldProblem problem) {

}
