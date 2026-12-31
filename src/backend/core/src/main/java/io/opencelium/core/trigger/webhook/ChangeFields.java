package io.opencelium.core.trigger.webhook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldRules;

/// A field is null when the body does not have it. Use the fields only when `errors` is empty: an incorrect field can be
/// null too.
record ChangeFields(@Nullable String name, @Nullable Boolean enabled, @Nullable CallForm callForm,
		@Nullable SignatureForm signature, @Nullable List<ExpectedParameter> parameters, List<FieldError> errors) {

	private static final Set<String> FIELDS = Set.of(FieldRules.NAME, FieldRules.ENABLED, WebhookFields.CALL_FORM,
			SignatureFields.SIGNATURE, ParameterFields.PARAMETERS);

	ChangeFields {
		parameters = parameters == null ? null : List.copyOf(parameters);
		errors = List.copyOf(errors);
	}

	static ChangeFields examine(Map<String, @Nullable Object> body, boolean hasASignature) {
		List<FieldError> errors = new ArrayList<>();
		String name = body.get(FieldRules.NAME) == null ? null : FieldRules.name(body, errors);
		Boolean enabled = body.get(FieldRules.ENABLED) == null ? null : FieldRules.requiredEnabled(body, errors);
		CallForm callForm = body.get(WebhookFields.CALL_FORM) == null ? null : WebhookFields.callForm(body, errors);
		SignatureForm signature = WebhookFields.signature(callForm, hasASignature, body, errors);
		List<ExpectedParameter> parameters = null;
		if (body.get(ParameterFields.PARAMETERS) != null) {
			ParameterFields examined = ParameterFields.examine(body.get(ParameterFields.PARAMETERS));
			errors.addAll(examined.errors());
			parameters = examined.parameters();
		}
		FieldRules.refuseOthers(FIELDS, body, errors);
		return new ChangeFields(name, enabled, callForm, signature, parameters, errors);
	}

}
