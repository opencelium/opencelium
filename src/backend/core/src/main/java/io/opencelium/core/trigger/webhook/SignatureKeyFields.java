package io.opencelium.core.trigger.webhook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldRules;

/// `signatureKey` is null when the body does not have it, and when `errors` names it.
record SignatureKeyFields(@Nullable SignatureKey signatureKey, List<FieldError> errors) {

	private static final Set<String> FIELDS = Set.of(WebhookFields.SIGNATURE_KEY);

	SignatureKeyFields {
		errors = List.copyOf(errors);
	}

	static SignatureKeyFields examine(Map<String, @Nullable Object> body) {
		List<FieldError> errors = new ArrayList<>();
		SignatureKey signatureKey = body.get(WebhookFields.SIGNATURE_KEY) == null ? null
				: FieldRules.textAs(SignatureKey::of, WebhookFields.SIGNATURE_KEY, body, errors);
		FieldRules.refuseOthers(FIELDS, body, errors);
		return new SignatureKeyFields(signatureKey, errors);
	}

}
