package io.opencelium.core.workflow.template;

import io.opencelium.core.workflow.shared.CheckResponse;

sealed interface TemplateMakeResult {

	record Made(TemplateView template) implements TemplateMakeResult {

	}

	record Invalid(CheckResponse check) implements TemplateMakeResult {

	}

	record WorkflowNotFound() implements TemplateMakeResult {

	}

	record TooLarge() implements TemplateMakeResult {

	}

	record NameInUse() implements TemplateMakeResult {

	}

}
