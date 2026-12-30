package io.opencelium.core.trigger.webhook;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;

record ParameterFields(List<ExpectedParameter> parameters, List<FieldError> errors) {

	static ParameterFields examine(@Nullable Object parameters) {
		throw new UnsupportedOperationException();
	}

}
