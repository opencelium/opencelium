package io.opencelium.core.workflow.template;

import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.acl.AccessLevel;

/// `owner` is the username of the owner, or `null` when the owner does not exist any more.
record TemplateListItem(String key, String name, @Nullable String description, @Nullable String owner,
		AccessLevel access, Map<String, @Nullable String> invokersByPlace) {

	/// Without the name, the description and the owner: a log line can show the text of a record.
	@Override
	public String toString() {
		return "TemplateListItem[key=" + key + "]";
	}

}
