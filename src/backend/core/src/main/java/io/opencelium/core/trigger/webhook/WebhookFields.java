package io.opencelium.core.trigger.webhook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldProblem;
import io.opencelium.core.trigger.shared.FieldRules;

/// `workflow`, `name` and `callForm` are null when `errors` names them. `signature` and `signatureKey` are also null when
/// the body does not have them.
record WebhookFields(@Nullable String workflow, @Nullable String name, boolean enabled, @Nullable CallForm callForm,
		@Nullable SignatureForm signature, @Nullable SignatureKey signatureKey, List<ExpectedParameter> parameters,
		List<FieldError> errors) {

	static final String CALL_FORM = "callForm";

	static final String SIGNATURE_KEY = "signatureKey";

	private static final Set<String> FIELDS = Set.of(FieldRules.WORKFLOW, FieldRules.NAME, FieldRules.ENABLED,
			CALL_FORM, SignatureFields.SIGNATURE, SIGNATURE_KEY, ParameterFields.PARAMETERS);

	WebhookFields {
		parameters = List.copyOf(parameters);
		errors = List.copyOf(errors);
	}

	static WebhookFields examine(Map<String, @Nullable Object> body) {
		List<FieldError> errors = new ArrayList<>();
		String workflow = FieldRules.text(FieldRules.WORKFLOW, body, errors);
		String name = FieldRules.name(body, errors);
		boolean enabled = FieldRules.enabled(body, errors);
		CallForm callForm = body.get(CALL_FORM) == null ? CallForm.LINK_AND_KEY : callForm(body, errors);
		SignatureForm signature = signature(callForm, false, body, errors);
		SignatureKey signatureKey = signatureKey(callForm, body, errors);
		ParameterFields parameters = ParameterFields.examine(body.get(ParameterFields.PARAMETERS));
		errors.addAll(parameters.errors());
		FieldRules.refuseOthers(FIELDS, body, errors);
		return new WebhookFields(workflow, name, enabled, callForm, signature, signatureKey, parameters.parameters(),
				errors);
	}

	static @Nullable CallForm callForm(Map<String, @Nullable Object> body, List<FieldError> errors) {
		return FieldRules.textAs(CallForm::of, CALL_FORM, body, errors);
	}

	/// `hasOne` is true for a webhook that has a signature already, so its body needs none.
	static @Nullable SignatureForm signature(@Nullable CallForm callForm, boolean hasOne,
			Map<String, @Nullable Object> body, List<FieldError> errors) {
		Object signature = body.get(SignatureFields.SIGNATURE);
		if (signature == null && callForm == CallForm.SIGNED && !hasOne) {
			errors.add(new FieldError(SignatureFields.SIGNATURE, FieldProblem.MISSING_FIELD));
		}
		SignatureFields examined = SignatureFields.examine(signature);
		errors.addAll(examined.errors());
		return examined.signature();
	}

	private static @Nullable SignatureKey signatureKey(@Nullable CallForm callForm, Map<String, @Nullable Object> body,
			List<FieldError> errors) {
		if (body.get(SIGNATURE_KEY) == null) {
			return null;
		}
		// Without a correct call form, nothing tells if the webhook has such a field.
		if (callForm != null && callForm != CallForm.SIGNED) {
			errors.add(new FieldError(SIGNATURE_KEY, FieldProblem.UNKNOWN_FIELD));
			return null;
		}
		return FieldRules.textAs(SignatureKey::of, SIGNATURE_KEY, body, errors);
	}

}
