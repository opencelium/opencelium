package io.opencelium.core.user.admin;

/** 1 field of the body of a make or of a change that breaks a rule. */
record FieldError(String field, FieldProblem problem) {

}
