package io.opencelium.core.workflow.template;

import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowError;

sealed interface TemplateChangeResult {

	record Changed(TemplateView template) implements TemplateChangeResult {

	}

	record Invalid(CheckResponse check) implements TemplateChangeResult {

	}

	record Refused(WorkflowError error) implements TemplateChangeResult {

	}

}
