package io.opencelium.core.workflow.template;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.TemplateBodyRules;
import io.opencelium.core.workflow.rules.TemplateFileRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.JsonSize;
import io.opencelium.core.workflow.shared.WorkflowBody;

record TemplateFile(String name, @Nullable String description, TemplateContent content) {

	static final int MAX_BYTES = 10 * 1024 * 1024;

	private static final int KNOWN_FORMAT = 1;

	static boolean hasKnownFormat(WorkflowBody body) {
		return Integer.valueOf(KNOWN_FORMAT).equals(body.fields().get(TemplateFileRules.FORMAT));
	}

	/// Only for a body without an error of `TemplateFileRules`.
	static TemplateFile of(WorkflowBody body) {
		Map<String, Object> fields = body.fields();
		Map<String, @Nullable String> invokersByPlace = new LinkedHashMap<>();
		((Map<?, ?>) fields.get(TemplateBodyRules.CONNECTORS)).forEach((place, value) -> invokersByPlace
			.put((String) place, (String) ((Map<?, ?>) value).get(TemplateFileRules.INVOKER)));
		@SuppressWarnings("unchecked")
		Map<String, Object> draft = (Map<String, Object>) fields.get(WorkflowRules.DRAFT);
		return new TemplateFile((String) fields.get(WorkflowRules.NAME),
				(String) fields.get(WorkflowRules.DESCRIPTION), new TemplateContent(invokersByPlace, draft));
	}

	Map<String, Object> toFields() {
		Map<String, Object> places = new LinkedHashMap<>();
		content.invokersByPlace()
			.forEach((place, invoker) -> places.put(place,
					Collections.singletonMap(TemplateFileRules.INVOKER, invoker)));
		Map<String, Object> fields = new LinkedHashMap<>();
		fields.put(TemplateFileRules.FORMAT, KNOWN_FORMAT);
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
