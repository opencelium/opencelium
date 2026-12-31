package io.opencelium.core.workflow.template;

import java.util.List;

import io.swagger.v3.oas.annotations.media.ArraySchema;
import io.swagger.v3.oas.annotations.media.Schema;

import io.opencelium.core.workflow.shared.WorkflowBody;

/// Only for the API description: the endpoint reads its body as a stream.
@Schema(name = "WorkflowTemplateDelete", description = "The workflow templates of a delete of more than 1.")
record TemplateDeleteForm(
		@ArraySchema(minItems = 1, arraySchema = @Schema(description = "1 to " + WorkflowBody.MAX_TEMPLATE_DELETE_KEYS
				+ " different template keys. A key that occurs 2 times counts 1 time.",
				requiredMode = Schema.RequiredMode.REQUIRED)) List<String> keys) {

}
