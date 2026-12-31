package io.opencelium.core.workflow.template;

import io.opencelium.core.workflow.shared.CheckResponse;

sealed interface TemplateRefusal extends TemplateExamination, TemplateMakeResult, TemplateDownloadResult {

	record Invalid(CheckResponse check) implements TemplateRefusal {

	}

	record WorkflowNotFound() implements TemplateRefusal {

	}

	record TooLarge() implements TemplateRefusal {

	}

}
