package io.opencelium.core.workflow.rules;

import java.util.List;

import io.opencelium.core.workflow.shared.CheckResponse;

/**
 * The result of the examination of 1 workflow.
 *
 * @param errors          the errors, 100 or less; empty when the workflow keeps the rules
 * @param warnings        the warnings, 100 or less; a warning does not refuse the workflow
 * @param globalVariables the names of the global variables that the nodes name, each 1 time and in the order of the
 *                        names. Only the examination of a workflow without an error gives them: the examination of an
 *                        incorrect workflow can stop early, and the warnings of a stored workflow come without names.
 */
public record CheckResult(List<Finding> errors, List<Finding> warnings, List<String> globalVariables) {

	public CheckResult {
		errors = List.copyOf(errors);
		warnings = List.copyOf(warnings);
		globalVariables = List.copyOf(globalVariables);
	}

	/** @return the JSON form of the errors and the warnings, each with its code and the fixed message of the code */
	public CheckResponse toResponse() {
		return new CheckResponse(errors.stream().map(CheckResult::entryOf).toList(),
				warnings.stream().map(CheckResult::entryOf).toList());
	}

	private static CheckResponse.Entry entryOf(Finding finding) {
		return new CheckResponse.Entry(finding.alias(), finding.path(), finding.code().code(), finding.code().message(),
				finding.position());
	}

}
