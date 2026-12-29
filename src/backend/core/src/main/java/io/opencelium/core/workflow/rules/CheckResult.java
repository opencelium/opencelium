package io.opencelium.core.workflow.rules;

import java.util.List;

import io.opencelium.core.workflow.shared.CheckResponse;

/**
 * {@code globalVariables} is complete only without an error, because the examination of an incorrect workflow can stop
 * early. The warnings of a stored workflow come without these names.
 */
public record CheckResult(List<Finding> errors, List<Finding> warnings, List<String> globalVariables) {

	public CheckResult {
		errors = List.copyOf(errors);
		warnings = List.copyOf(warnings);
		globalVariables = List.copyOf(globalVariables);
	}

	public CheckResponse toResponse() {
		return new CheckResponse(errors.stream().map(CheckResult::entryOf).toList(),
				warnings.stream().map(CheckResult::entryOf).toList());
	}

	private static CheckResponse.Entry entryOf(Finding finding) {
		return new CheckResponse.Entry(finding.alias(), finding.path(), finding.code().code(), finding.message(),
				finding.position(), finding.line());
	}

}
