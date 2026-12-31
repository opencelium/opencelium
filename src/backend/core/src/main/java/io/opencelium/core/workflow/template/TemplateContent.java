package io.opencelium.core.workflow.template;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

/// The places of a workflow template, each with the name of its invoker or `null`, and the draft, whose nodes name the
/// places.
record TemplateContent(Map<String, @Nullable String> invokersByPlace, Map<String, Object> draft) {

	TemplateContent {
		// Not Map.copyOf: it refuses null and loses the order.
		invokersByPlace = Collections.unmodifiableMap(new LinkedHashMap<>(invokersByPlace));
		draft = Collections.unmodifiableMap(new LinkedHashMap<>(draft));
	}

	/// Only the number of places: a value of a node can be a credential, and a log line can show the text of a record.
	@Override
	public String toString() {
		return "TemplateContent[places=" + invokersByPlace.size() + "]";
	}

}
