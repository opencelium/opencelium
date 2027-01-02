package io.opencelium.core.workflow.template;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowForm;

@JsonInclude(JsonInclude.Include.ALWAYS)
@Schema(name = "WorkflowTemplate", description = "The read form of a workflow template. Each field is in the body, also a"
		+ " field with null.")
record WorkflowTemplateResponse(@Schema(description = "The template key.") String key,
		@Schema(description = "The name of the workflow template.") String name,
		@Schema(description = "The description, or null.") @Nullable String description,
		@Schema(description = "The username of the owner, or null when the owner does not exist any more.")
		@Nullable String owner,
		@Schema(description = "The access level of the OpenCelium user on the workflow template: view, edit, delete or"
				+ " admin.") String access,
		@Schema(description = "The places of the connectors, by the name of the place.") Map<String, Place> connectors,
		@Schema(description = "The names of the global variables in the references of the nodes.")
		List<String> globalVariables,
		@Schema(description = "The nodes, their order and the layout. A node with a connector names the place of the"
				+ " connector.", implementation = WorkflowForm.DraftForm.class) Map<String, Object> draft,
		@Schema(description = "A warning possible-credential for each header, query parameter, field of a body and input"
				+ " of a script, and for each field in their values, that has the name of a credential and a typed value. A"
				+ " typed value counts only for the nearest such name above it. A query in the url gives 1 warning for the"
				+ " field url. After them, the response of an upload of an old template file has a warning part-removed for"
				+ " each removed part. Core does not keep it, so a read does not have it. The last ones are a warning"
				+ " stop-script for each stop script of the conversion of an old template file, with its cause and repair."
				+ " The list has 100 warnings or less.") List<CheckResponse.Entry> warnings) {

	static ResponseEntity<WorkflowTemplateResponse> of(HttpStatus status, TemplateView template) {
		return ResponseEntity.status(status)
			.eTag("\"" + template.revision() + "\"")
			.body(new WorkflowTemplateResponse(template.key(), template.name(), template.description(),
					template.owner(), template.access().name().toLowerCase(Locale.ROOT),
					placesOf(template.content().invokersByPlace()), template.globalVariables(),
					template.content().draft(), template.warnings()));
	}

	static Map<String, Place> placesOf(Map<String, @Nullable String> invokersByPlace) {
		Map<String, Place> places = new LinkedHashMap<>();
		invokersByPlace.forEach((name, invoker) -> places.put(name, new Place(invoker)));
		return places;
	}

	/// Without a value of the workflow template: Spring writes the body of a response to the log.
	@Override
	public String toString() {
		return "WorkflowTemplateResponse[key=" + key + "]";
	}

	@JsonInclude(JsonInclude.Include.ALWAYS)
	@Schema(name = "WorkflowTemplatePlace", description = "The place of a connector in a workflow template.")
	record Place(@Schema(description = "The invoker name of the connector that the workflow used, or null when the"
			+ " OpenCelium user of the make did not have the access level view on the connector or on its invoker. An"
			+ " upload takes the name or null from the template file.")
	@Nullable String invoker) {

	}

}
