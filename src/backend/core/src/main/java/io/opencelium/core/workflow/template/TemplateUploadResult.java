package io.opencelium.core.workflow.template;

import org.jspecify.annotations.Nullable;

sealed interface TemplateUploadResult
		permits TemplateUploadResult.UnknownFormat, TemplateUploadResult.InvalidOldTemplate,
		TemplateUploadResult.IncompleteOldTemplate, TemplateMakeResult {

	record UnknownFormat() implements TemplateUploadResult {

	}

	/// `index` is `null` when the error is at no step, or when the step has no index.
	record InvalidOldTemplate(@Nullable String index) implements TemplateUploadResult {

		/// Without the index, which is a text of the file: a log line can show the text of a record.
		@Override
		public String toString() {
			return "InvalidOldTemplate[]";
		}

	}

	record IncompleteOldTemplate(String index, String step) implements TemplateUploadResult {

		/// Without the index and the step, which are texts of the file.
		@Override
		public String toString() {
			return "IncompleteOldTemplate[]";
		}

	}

}
