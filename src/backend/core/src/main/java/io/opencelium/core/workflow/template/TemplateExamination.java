package io.opencelium.core.workflow.template;

import java.util.List;

sealed interface TemplateExamination permits TemplateExamination.Passed, TemplateRefusal {

	record Passed(TemplateFile file, List<String> globalVariables) implements TemplateExamination {

		public Passed {
			globalVariables = List.copyOf(globalVariables);
		}

	}

}
