package io.opencelium.core.workflow.template;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import io.opencelium.core.workflow.shared.WorkflowBody;

record TemplateKeys(List<String> keys) {

	private static final String KEYS = "keys";

	TemplateKeys {
		keys = List.copyOf(keys);
	}

	/// Empty for a body that is not `keys` alone, with 1 to [WorkflowBody#MAX_TEMPLATE_DELETE_KEYS] different texts.
	static Optional<TemplateKeys> of(WorkflowBody body) {
		if (body.fields().size() != 1 || !(body.fields().get(KEYS) instanceof List<?> entries)) {
			return Optional.empty();
		}
		Set<String> keys = new LinkedHashSet<>();
		for (Object entry : entries) {
			if (!(entry instanceof String key)) {
				return Optional.empty();
			}
			keys.add(key);
		}
		return keys.isEmpty() || keys.size() > WorkflowBody.MAX_TEMPLATE_DELETE_KEYS ? Optional.empty()
				: Optional.of(new TemplateKeys(List.copyOf(keys)));
	}

}
