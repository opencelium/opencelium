package io.opencelium.core.workflow.template;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/// Only for the API description: the endpoint reads its body as a stream.
@Schema(name = "WorkflowTemplateChange", description = "The body of a change of a workflow template. Each field is"
		+ " optional, and a field that is not in the body stays as it is.")
record TemplateChangeForm(
		@Schema(description = "The new name of the workflow template, 1 to 100 characters without control characters. The"
				+ " owner can use a name only 1 time, not case-sensitive.") @Nullable String name,
		@Schema(description = "The new description, at most 1,000 characters. null removes the description.")
		@Nullable String description) {

}
