package io.opencelium.core.connector.shared;

/** 1 field of the body of a make or of a change that breaks a rule of the body table. */
public record FieldError(String field, FieldProblem problem) {

}
