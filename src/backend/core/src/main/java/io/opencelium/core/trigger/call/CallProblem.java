package io.opencelium.core.trigger.call;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldErrorEntry;

/// Not the `ProblemDetail` of Spring: Spring fills its field `instance` with the path of the request, and the path can
/// hold the access key.
record CallProblem(String title, int status, String detail, String code,
		@JsonInclude(JsonInclude.Include.NON_NULL) @Nullable List<FieldErrorEntry> errors) {

}
