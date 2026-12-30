package io.opencelium.core.trigger.call;

/// Not the `ProblemDetail` of Spring: Spring fills its field `instance` with the path of the request, and the path can
/// hold the access key.
record CallProblem(String title, int status, String detail, String code) {

}
