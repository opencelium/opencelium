package io.opencelium.core.user.admin;

/**
 * 1 field of the body of a make or of a change that breaks a rule.
 *
 * @param field   the name of the field in the body
 * @param problem the rule that the field breaks
 */
record FieldError(String field, FieldProblem problem) {

}
