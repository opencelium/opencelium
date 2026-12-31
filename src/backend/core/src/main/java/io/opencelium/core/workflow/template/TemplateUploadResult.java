package io.opencelium.core.workflow.template;

sealed interface TemplateUploadResult permits TemplateUploadResult.UnknownFormat, TemplateMakeResult {

	record UnknownFormat() implements TemplateUploadResult {

	}

}
