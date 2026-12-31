package io.opencelium.core.workflow.template;

import io.opencelium.core.workflow.shared.CheckResponse;

sealed interface TemplateDownloadResult
		permits TemplateDownloadResult.Downloaded, TemplateDownloadResult.PossibleCredential, TemplateRefusal {

	record Downloaded(TemplateFile file) implements TemplateDownloadResult {

	}

	record PossibleCredential(CheckResponse check) implements TemplateDownloadResult {

	}

}
