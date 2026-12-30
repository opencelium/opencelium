package io.opencelium.core.trigger.webhook;

import java.util.List;

import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldErrorEntry;

@Schema(name = "WebhookErrors", description = "The more field of the error invalid-webhook.")
record WebhookErrors(@Schema(description = "Only in the error invalid-webhook: each field of the body that breaks a"
		+ " rule.") List<FieldErrorEntry> errors) {

	static WebhookErrors of(List<FieldError> errors) {
		return new WebhookErrors(errors.stream().map(FieldErrorEntry::of).toList());
	}

}
