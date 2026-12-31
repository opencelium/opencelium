package io.opencelium.core.workflow.template;

import java.util.List;

import org.jspecify.annotations.Nullable;

/// `owner` is the username of the owner, or `null` when the owner does not exist any more.
record TemplateView(String key, String name, @Nullable String description, @Nullable String owner,
		TemplateContent content, List<String> globalVariables, long revision) {

	TemplateView {
		globalVariables = List.copyOf(globalVariables);
	}

	/// Without the name, the description and the owner: a log line can show the text of a record.
	@Override
	public String toString() {
		return "TemplateView[key=" + key + ", revision=" + revision + "]";
	}

}
