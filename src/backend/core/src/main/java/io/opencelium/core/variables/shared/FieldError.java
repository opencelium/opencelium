package io.opencelium.core.variables.shared;

/** 1 field of the body of a request to a global variable that breaks a rule. */
public record FieldError(String field, FieldProblem problem) {

}
