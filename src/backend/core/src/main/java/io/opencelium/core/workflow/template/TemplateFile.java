package io.opencelium.core.workflow.template;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.TemplateBodyRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.JsonSize;
import io.opencelium.core.workflow.shared.WorkflowBody;

record TemplateFile(String name, @Nullable String description, TemplateContent content) {

	static final int MAX_BYTES = 10 * 1024 * 1024;

	private static final int FORMAT = 1;

	/// Only for a body without an error of `TemplateFileRules`.
	static TemplateFile of(WorkflowBody body) {
		throw new UnsupportedOperationException();
	}

	Map<String, Object> toFields() {
		Map<String, Object> places = new LinkedHashMap<>();
		content.invokersByPlace()
			.forEach((place, invoker) -> places.put(place, Collections.singletonMap("invoker", invoker)));
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put("format", FORMAT);
		fields.put(WorkflowRules.NAME, name);
		fields.put(WorkflowRules.DESCRIPTION, description);
		fields.put(TemplateBodyRules.CONNECTORS, places);
		fields.put(WorkflowRules.DRAFT, content.draft());
		return fields;
	}

	boolean isTooLarge() {
		return JsonSize.isLargerThan(MAX_BYTES, toFields());
	}

	/// Without the name and the description: a log line can show the text of a record.
	@Override
	public String toString() {
		return "TemplateFile[content=" + content + "]";
	}

}
