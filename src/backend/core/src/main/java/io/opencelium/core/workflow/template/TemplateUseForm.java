package io.opencelium.core.workflow.template;

import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/// Only for the API description: the endpoint reads its body as a stream.
@Schema(name = "WorkflowTemplateUse", description = "The body of the use of a workflow template.")
record TemplateUseForm(
		@Schema(description = "The workflow name of the new workflow, 1 to 100 characters without control characters. The"
				+ " owner can use a name only 1 time, not case-sensitive.",
				requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@Schema(description = "The description of the new workflow, at most 1,000 characters, or null. Without it, the"
				+ " workflow gets the description of the workflow template.") @Nullable String description,
		@Schema(description = "The connector key for each place, by the name of the place. Each place needs 1 connector,"
				+ " on which the OpenCelium user has the access level execute. 2 places can have the same connector.")
		Map<String, String> connectors) {

}
