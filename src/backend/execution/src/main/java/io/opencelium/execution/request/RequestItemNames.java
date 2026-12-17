package io.opencelium.execution.request;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.Header;
import io.opencelium.common.invoker.Items;
import io.opencelium.common.invoker.Parameter;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.common.invoker.Request;

/**
 * The names of the items that the placeholders of a request or of a text name. For a request, they are the items that
 * the {@link RequestBuilder} takes a value for: the placeholders of the URL, of the default value of each parameter and
 * of each field at each depth, also of {@code items}, and of the value of each header that the HTTP client does not set
 * itself. The field {@code query} of a GraphQL body is plain text, so its braces name no item. The class reads a text
 * once, from left to right, and it never makes a value.
 * <p>
 * A text with an incorrect placeholder gives the names before it: the builder refuses that text with its own exception
 * when it builds the request, so the class never refuses it.
 */
public final class RequestItemNames {

	private static final String GRAPHQL_QUERY = "query";

	private RequestItemNames() {
	}

	/**
	 * @param request the request of an operation or of an authentication step
	 * @return the name of each item that a placeholder of the request names, each name 1 time, in the order of the texts
	 */
	public static Set<String> of(Request request) {
		Set<String> names = new LinkedHashSet<>();
		addValueNames(request.url(), names);
		orEmpty(request.params()).forEach(parameter -> addValueNames(parameter.value(), names));
		for (Header header : orEmpty(request.headers())) {
			if (header.value() != null
					&& !RequestBuilder.RESTRICTED_HEADERS.contains(header.name().toLowerCase(Locale.ROOT))) {
				addValueNames(header.value(), names);
			}
		}
		if (request.schema() != null) {
			addBodyNames(request.schema(), names);
		}
		return names;
	}

	/**
	 * @param text a text that can hold placeholders, for example the text of a computed item
	 * @return the name of each item that a placeholder of the text names, each name 1 time, in the order of the text
	 */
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

	/** @param plainText {@code true} for the query of a GraphQL body, whose value is plain text */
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

	/** The default value of a parameter or of a field is a text, or a number or a boolean, which has no placeholder. */
	private static void addValueNames(Object value, Set<String> names) {
		if (value instanceof String text) {
			try {
				PlaceholderText.forEachName(text, names::add);
			}
			catch (IllegalArgumentException incorrect) {
				// The names before the incorrect placeholder or the step reference are in the set. The builder refuses
				// the text when it builds the request, so the class has nothing more to say about it.
			}
		}
	}

	private static <T> List<T> orEmpty(List<T> list) {
		return list == null ? List.of() : list;
	}

}
