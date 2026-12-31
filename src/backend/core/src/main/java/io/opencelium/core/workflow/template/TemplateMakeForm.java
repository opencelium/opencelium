package io.opencelium.core.workflow.template;

import java.util.Map;

import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.Nullable;

/// Only for the API description: the endpoint reads its body as a stream.
@Schema(name = "WorkflowTemplateMake", description = "The body of the make of a workflow template.")
record TemplateMakeForm(
		@Schema(description = "The name of the workflow template, 1 to 100 characters without control characters. The"
				+ " owner can use a name only 1 time, not case-sensitive.",
				requiredMode = Schema.RequiredMode.REQUIRED) String name,
		@Schema(description = "The description, at most 1,000 characters, or null.") @Nullable String description,
		@Schema(description = "The workflow key of the workflow of the content. The OpenCelium user needs the access"
				+ " level view on it.", requiredMode = Schema.RequiredMode.REQUIRED) String workflow,
		@Schema(description = "The name of the place of a connector, by the connector key of the workflow. A name has the"
				+ " form of an ID and occurs only 1 time. A connector without a name here gets connector_1, connector_2 and"
				+ " so on, in the order of the workflow.") Map<String, String> connectors) {

}
