package io.opencelium.execution.request;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.invoker.Request;

/**
 * Must find each item that {@link RequestBuilder} takes a value for: the run sends no authentication step for an item
 * that is missing here.
 */
public final class RequestItemNames {

	private static final String GRAPHQL_QUERY = "query";

	private RequestItemNames() {
	}

	public static Set<String> of(Request request) {
		Set<String> names = new LinkedHashSet<>();
		addValueNames(request.url(), names);
		orEmpty(request.params()).forEach(parameter -> addValueNames(parameter.value(), names));
		for (Header header : orEmpty(request.headers())) {
			if (header.value() != null && !RequestHeaders.isWrittenByTheHttpClient(header.name())) {
				addValueNames(header.value(), names);
			}
		}
		if (request.schema() != null) {
			addBodyNames(request.schema(), names);
		}
		return names;
	}

	public static Set<String> of(String text) {
		Set<String> names = new LinkedHashSet<>();
		addValueNames(text, names);
		return names;
	}

	private static void addBodyNames(Body body, Set<String> names) {
		boolean graphql = Boolean.TRUE.equals(body.graphql());
		for (Field field : orEmpty(body.fields())) {
			addFieldNames(field, graphql && GRAPHQL_QUERY.equals(field.name()), names);
		}
		addItemsNames(body.items(), names);
	}

	private static void addFieldNames(Field field, boolean plainText, Set<String> names) {
		if (!plainText) {
			addValueNames(field.value(), names);
		}
		orEmpty(field.fields()).forEach(child -> addFieldNames(child, false, names));
		addItemsNames(field.items(), names);
	}

	private static void addItemsNames(Items items, Set<String> names) {
		if (items != null) {
			orEmpty(items.fields()).forEach(field -> addFieldNames(field, false, names));
			addItemsNames(items.items(), names);
		}
	}

	private static void addValueNames(Object value, Set<String> names) {
		if (value instanceof String text) {
			try {
				PlaceholderText.forEachName(text, names::add);
			}
			catch (IllegalArgumentException incorrect) {
				// The request builder refuses this text when it builds the request.
			}
		}
	}

	private static <T> List<T> orEmpty(List<T> list) {
		return list == null ? List.of() : list;
	}

}
