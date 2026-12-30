package io.opencelium.core.trigger.webhook;

import java.util.List;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;

/// `workflow`, `name` and `callForm` are null when `errors` names them.
record WebhookFields(@Nullable String workflow, @Nullable String name, boolean enabled, @Nullable CallForm callForm,
		List<FieldError> errors) {

	static WebhookFields examine(Map<String, @Nullable Object> body) {
		throw new UnsupportedOperationException();
	}

}
