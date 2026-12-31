package io.opencelium.core.workflow.template;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.rules.TemplateBodyRules;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.core.workflow.shared.WorkflowBody;

record TemplateMakeRequest(String name, @Nullable String description, String workflowKey,
		Map<String, String> placeNames) {

	TemplateMakeRequest {
		placeNames = Collections.unmodifiableMap(new LinkedHashMap<>(placeNames));
	}

	/// Only for a body without an error of [TemplateBodyRules#examine] or [TemplateBodyRules#examineDownload].
	static TemplateMakeRequest of(WorkflowBody body) {
		Map<String, Object> fields = body.fields();
		Map<String, String> placeNames = new LinkedHashMap<>();
		if (fields.get(TemplateBodyRules.CONNECTORS) instanceof Map<?, ?> connectors) {
			connectors.forEach((key, name) -> placeNames.put((String) key, (String) name));
		}
		return new TemplateMakeRequest((String) fields.get(WorkflowRules.NAME),
				(String) fields.get(WorkflowRules.DESCRIPTION), (String) fields.get(TemplateBodyRules.WORKFLOW),
				placeNames);
	}

	/// Without the texts of the body: a log line can show the text of a record.
	@Override
	public String toString() {
		return "TemplateMakeRequest[places=" + placeNames.size() + "]";
	}

}
