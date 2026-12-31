package io.opencelium.core.workflow.template;

import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.shared.WorkflowForm;

/// Only for the API description: the endpoint reads its body as a stream.
@Schema(name = "WorkflowTemplateFile", description = "A template file, as the body of its upload.")
record TemplateFileForm(
		@Schema(description = "The form of the file: the number 1.",
				requiredMode = Schema.RequiredMode.REQUIRED) int format,
		@Schema(description = "The name of the workflow template, 1 to 100 characters without control characters. The"
				+ " owner can use a name only 1 time, not case-sensitive.",
				requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@Schema(description = "The description, at most 1,000 characters, or null.") @Nullable String description,
		@Schema(description = "The places of the connectors, by the name of the place. A name has the form of an ID, and"
				+ " at least 1 node names the place. The invoker name of a place has 1 to 100 characters without control"
				+ " characters, or it is null.",
				requiredMode = Schema.RequiredMode.REQUIRED) Map<String, WorkflowTemplateResponse.Place> connectors,
		@Schema(description = "The nodes, their order and the layout. A node with a connector names a place of the field"
				+ " connectors.", implementation = WorkflowForm.DraftForm.class,
				requiredMode = Schema.RequiredMode.REQUIRED) Map<String, Object> draft) {

}
