package io.opencelium.core.workflow.rules;

import java.util.List;

/**
 * The result of the examination of 1 workflow.
 *
 * @param errors   the errors, 100 or less; empty when the workflow keeps the rules
 * @param warnings the warnings, 100 or less; a warning does not refuse the workflow
 */
public record CheckResult(List<Finding> errors, List<Finding> warnings) {

	public CheckResult {
		errors = List.copyOf(errors);
		warnings = List.copyOf(warnings);
	}

}
