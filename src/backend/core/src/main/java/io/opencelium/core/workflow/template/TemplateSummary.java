package io.opencelium.core.workflow.template;

import java.util.List;
import java.util.Map;

import org.bson.Document;
import org.jspecify.annotations.Nullable;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

record TemplateSummary(String key, String name, String nameKey, @Nullable String description, AccessRule rule,
		Map<String, @Nullable String> invokersByPlace) {

	static String[] fields() {
		return new String[] { WorkflowTemplateDocument.NAME, WorkflowTemplateDocument.NAME_KEY,
				WorkflowTemplateDocument.DESCRIPTION, WorkflowTemplateDocument.OWNER, WorkflowTemplateDocument.ACL,
				WorkflowTemplateDocument.PLACES };
	}

	static TemplateSummary of(Document fields) {
		List<WorkflowTemplateDocument.StoredPlace> places = fields
			.getList(WorkflowTemplateDocument.PLACES, Document.class, List.of())
			.stream()
			.map(place -> new WorkflowTemplateDocument.StoredPlace(
					place.getString(WorkflowTemplateDocument.StoredPlace.NAME),
					place.getString(WorkflowTemplateDocument.StoredPlace.INVOKER)))
			.toList();
		return new TemplateSummary(fields.getString(WorkflowTemplateDocument.ID),
				fields.getString(WorkflowTemplateDocument.NAME), fields.getString(WorkflowTemplateDocument.NAME_KEY),
				fields.getString(WorkflowTemplateDocument.DESCRIPTION), StoredAclMapping.toRule(fields),
				WorkflowTemplateDocument.invokersByPlaceOf(places));
	}

	/// Without the user IDs, the name and the description: a log line can show the text of a record.
	@Override
	public String toString() {
		return "TemplateSummary[key=" + key + "]";
	}

}
