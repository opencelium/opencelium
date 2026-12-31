package io.opencelium.core.workflow.template;

import java.util.Map;

import org.jspecify.annotations.Nullable;

record TemplateFile(String name, @Nullable String description, TemplateContent content) {

	Map<String, Object> toFields() {
		throw new UnsupportedOperationException();
	}

}
