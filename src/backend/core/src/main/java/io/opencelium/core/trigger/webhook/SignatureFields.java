package io.opencelium.core.trigger.webhook;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;

/// `signature` is null when the body does not have it, and when `errors` is not empty.
record SignatureFields(@Nullable SignatureForm signature, List<FieldError> errors) {

	static SignatureFields examine(@Nullable Object signature) {
		throw new UnsupportedOperationException();
	}

}
