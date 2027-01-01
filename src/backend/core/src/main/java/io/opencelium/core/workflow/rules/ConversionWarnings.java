package io.opencelium.core.workflow.rules;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

import io.opencelium.core.workflow.shared.CheckResponse;
import io.opencelium.core.workflow.shared.WorkflowBody;

/// The warnings of the conversion of an old template file, with the limits of the other warnings. Each path is a path
/// in the converted template file.
public final class ConversionWarnings {

	private final Findings findings = new Findings(_ -> false, Set.of());

	private final JsonPart nodes = JsonPart.of(new WorkflowBody(Map.of()))
		.at(WorkflowRules.DRAFT)
		.at(WorkflowRules.NODES);

	/// Without a field, the node is the stop script.
	public void stopScript(String alias, List<String> fields) {
		add(CheckCode.STOP_SCRIPT, alias, fields);
	}

	public void partRemoved(String alias, List<String> fields) {
		add(CheckCode.PART_REMOVED, alias, fields);
	}

	public List<CheckResponse.Entry> entries() {
		return findings.toResult(List.of()).toResponse().warnings();
	}

	/// The warnings of `first` come first, and the limits are for the 2 lists together.
	public static List<CheckResponse.Entry> before(List<CheckResponse.Entry> first, List<CheckResponse.Entry> then) {
		List<CheckResponse.Entry> together = new ArrayList<>();
		int pathCharacters = 0;
		for (CheckResponse.Entry warning : Stream.concat(first.stream(), then.stream()).toList()) {
			if (Findings.isAtTheLimit(together.size(), pathCharacters)) {
				break;
			}
			together.add(warning);
			pathCharacters += warning.path().length();
		}
		return together;
	}

	private void add(CheckCode code, String alias, List<String> fields) {
		// First: a file can have very many parts with long paths, and each path is built only when it is kept.
		if (findings.isFullOfWarnings()) {
			return;
		}
		JsonPart part = nodes.at(alias);
		for (String field : fields) {
			part = part.at(field);
		}
		findings.addWarning(part, code);
	}

}
