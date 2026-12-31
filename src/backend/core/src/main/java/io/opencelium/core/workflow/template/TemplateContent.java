package io.opencelium.core.workflow.template;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.workflow.shared.JsonSize;

/// The places of a workflow template, each with the name of its invoker or `null`, and the draft, whose nodes name the
/// places.
record TemplateContent(Map<String, @Nullable String> invokersByPlace, Map<String, Object> draft) {

	static final int MAX_FILE_BYTES = 10 * 1024 * 1024;

	private static final int FILE_FORMAT = 1;

	TemplateContent {
		// Not Map.copyOf: it refuses null and loses the order.
		invokersByPlace = Collections.unmodifiableMap(new LinkedHashMap<>(invokersByPlace));
		draft = Collections.unmodifiableMap(new LinkedHashMap<>(draft));
	}

	boolean isTooLargeForAFile(String name, @Nullable String description) {
		Map<String, Object> places = new LinkedHashMap<>();
		invokersByPlace.forEach((place, invoker) -> places.put(place, Collections.singletonMap("invoker", invoker)));
		Map<String, Object> file = new LinkedHashMap<>();
		file.put("format", FILE_FORMAT);
		file.put("name", name);
		file.put("description", description);
		file.put("connectors", places);
		file.put("draft", draft);
		return JsonSize.isLargerThan(MAX_FILE_BYTES, file);
	}

	/// Only the number of places: a value of a node can be a credential, and a log line can show the text of a record.
	@Override
	public String toString() {
		return "TemplateContent[places=" + invokersByPlace.size() + "]";
	}

}
