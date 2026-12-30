package io.opencelium.core.trigger.webhook;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldProblem;
import io.opencelium.core.trigger.shared.FieldRules;

/// `workflow`, `name` and `callForm` are null when `errors` names them.
record WebhookFields(@Nullable String workflow, @Nullable String name, boolean enabled, @Nullable CallForm callForm,
		List<ExpectedParameter> parameters, List<FieldError> errors) {

	private static final String CALL_FORM = "callForm";

	private static final Set<String> FIELDS = Set.of(FieldRules.WORKFLOW, FieldRules.NAME, FieldRules.ENABLED,
			CALL_FORM, ParameterFields.PARAMETERS);

	WebhookFields {
		parameters = List.copyOf(parameters);
		errors = List.copyOf(errors);
	}

	static WebhookFields examine(Map<String, @Nullable Object> body) {
		List<FieldError> errors = new ArrayList<>();
		String workflow = FieldRules.text(FieldRules.WORKFLOW, body, errors);
		String name = FieldRules.name(body, errors);
		boolean enabled = FieldRules.enabled(body, errors);
		CallForm callForm = callForm(body, errors);
		ParameterFields parameters = ParameterFields.examine(body.get(ParameterFields.PARAMETERS));
		errors.addAll(parameters.errors());
		FieldRules.refuseOthers(FIELDS, body, errors);
		return new WebhookFields(workflow, name, enabled, callForm, parameters.parameters(), errors);
	}

	private static @Nullable CallForm callForm(Map<String, @Nullable Object> body, List<FieldError> errors) {
		if (body.get(CALL_FORM) == null) {
			return CallForm.LINK_AND_KEY;
		}
		String text = FieldRules.text(CALL_FORM, body, errors);
		if (text == null) {
			return null;
		}
		Optional<CallForm> callForm = CallForm.of(text);
		if (callForm.isEmpty()) {
			errors.add(new FieldError(CALL_FORM, FieldProblem.WRONG_FORM));
		}
		return callForm.orElse(null);
	}

}
