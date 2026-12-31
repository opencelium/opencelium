package io.opencelium.core.workflow.template;

sealed interface TemplateMakeResult extends TemplateUploadResult
		permits TemplateMakeResult.Made, TemplateMakeResult.NameInUse, TemplateRefusal {

	record Made(TemplateView template) implements TemplateMakeResult {

	}

	record NameInUse() implements TemplateMakeResult {

	}

}
