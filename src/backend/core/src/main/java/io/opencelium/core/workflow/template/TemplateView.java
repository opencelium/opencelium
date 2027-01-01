package io.opencelium.core.workflow.template;

import java.util.List;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.acl.AccessLevel;
import io.opencelium.core.workflow.shared.CheckResponse;

/// `owner` is the username of the owner, or `null` when the owner does not exist any more.
record TemplateView(String key, String name, @Nullable String description, @Nullable String owner,
		AccessLevel access, TemplateContent content, List<String> globalVariables,
		List<CheckResponse.Entry> warnings, long revision) {

	TemplateView {
		globalVariables = List.copyOf(globalVariables);
		warnings = List.copyOf(warnings);
	}

	/// Without the name, the description and the owner: a log line can show the text of a record.
	@Override
	public String toString() {
		return "TemplateView[key=" + key + ", revision=" + revision + "]";
	}

}
