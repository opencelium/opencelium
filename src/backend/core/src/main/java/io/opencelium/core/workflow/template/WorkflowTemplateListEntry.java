package io.opencelium.core.workflow.template;

import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "WorkflowTemplateListItem", description = "A workflow template of the list. Each field is in the entry,"
		+ " also a field with null. The entry has no part of the draft.")
record WorkflowTemplateListEntry(@Schema(description = "The template key.") String key,
		@Schema(description = "The name of the workflow template.") String name,
		@Schema(description = "The description, or null.") @Nullable String description,
		@Schema(description = "The username of the owner, or null when the owner does not exist any more.")
		@Nullable String owner,
		@Schema(description = "The access level of the OpenCelium user on the workflow template: view, edit, delete or"
				+ " admin.") String access,
		@Schema(description = "The places of the connectors, by the name of the place.")
		Map<String, WorkflowTemplateResponse.Place> connectors) {

	static WorkflowTemplateListEntry of(TemplateListItem item) {
		return new WorkflowTemplateListEntry(item.key(), item.name(), item.description(), item.owner(),
				item.access().name().toLowerCase(Locale.ROOT),
				WorkflowTemplateResponse.placesOf(item.invokersByPlace()));
	}

	/// Without the name, the description and the owner: Spring writes the body of a response to the log.
	@Override
	public String toString() {
		return "WorkflowTemplateListEntry[key=" + key + "]";
	}

}
