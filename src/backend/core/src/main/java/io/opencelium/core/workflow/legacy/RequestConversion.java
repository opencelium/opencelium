package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.core.invoker.names.OldQuery;
import io.opencelium.execution.request.RequestUrl;

/// Converts the old request of 1 method into the fields `method`, `url` and `request` of its node. 1 object is for 1
/// method.
final class RequestConversion {

	private static final String METHOD = "method";

	private static final String URL = "url";

	private static final String REQUEST = "request";

	private static final String QUERY = "query";

	private static final String HEADER = "header";

	private static final String BODY = "body";

	private static final String FIELDS = "fields";

	private static final String BODY_WITHOUT_A_RULE = "a body in a format without a conversion rule";

	private final Map<?, ?> old;

	private final FieldBindings.@Nullable Target bound;

	private final Consumer<List<String>> removedParts;

	private final Map<String, Object> request = new LinkedHashMap<>();

	private boolean removedAFilledName;

	/// `removedParts` gets the path below the node of each removed part. The list is correct only during the call.
	RequestConversion(Map<?, ?> old, FieldBindings.@Nullable Target bound, Consumer<List<String>> removedParts) {
		this.old = old;
		this.bound = bound;
		this.removedParts = removedParts;
	}

	void writeTo(Map<String, Object> node) {
		if (old.get(METHOD) instanceof String method) {
			node.put(METHOD, method);
		}
		urlAndQuery(node);
		header();
		body();
		if (!request.isEmpty()) {
			node.put(REQUEST, request);
		}
	}

	/// True when the query had a name with a reference or a placeholder. No stop script can stand in a name.
	boolean removedAFilledName() {
		return removedAFilledName;
	}

	private void urlAndQuery(Map<String, Object> node) {
		Object endpoint = old.get("endpoint");
		if (endpoint instanceof Map<?, ?> object && ValueConversion.isMarked(object)) {
			node.put(URL, StopScript.field(StopScript.MARKED_VALUE, null));
		}
		else if (endpoint instanceof String text) {
			String url = text.strip();
			int queryStart = OldQuery.startOf(url);
			node.put(URL, urlOf(queryStart < 0 ? url : url.substring(0, queryStart)));
			if (queryStart >= 0) {
				query(url.substring(queryStart + 1));
			}
		}
	}

	private static Object urlOf(String address) {
		if (OldReference.foundIn(address) != OldReference.Found.NONE) {
			return StopScript.field(StopScript.A_REFERENCE, null);
		}
		// No part of a path can be removed, because the request would go to another URL.
		if (ValueConversion.isPaging(address)) {
			return StopScript.field("a paging value in the path of the URL", null);
		}
		return withEscapedColons(ValueConversion.escaped(address));
	}

	/// A colon in the path starts a path parameter, but not in braces.
	private static String withEscapedColons(String url) {
		int i = RequestUrl.endOfHost(url);
		StringBuilder escaped = new StringBuilder(url.substring(0, i));
		while (i < url.length()) {
			char character = url.charAt(i);
			int end = i + 1;
			if (character == '{') {
				int close = url.indexOf('}', i);
				end = close < 0 ? url.length() : close + 1;
			}
			else if (character == ':') {
				escaped.append('\\');
			}
			escaped.append(url, i, end);
			i = end;
		}
		return escaped.toString();
	}

	private void query(String text) {
		Map<String, List<OldQuery.Pair>> parameters = OldQuery.pairsOf(text)
			.stream()
			.collect(Collectors.groupingBy(OldQuery.Pair::name, LinkedHashMap::new, Collectors.toList()));
		Map<String, Object> query = new LinkedHashMap<>();
		parameters.forEach((name, pairs) -> {
			if (ValueConversion.isPaging(name)) {
				removed(QUERY, name);
				return;
			}
			// The old engine filled the full URL, but a run sends a name as it is.
			if (OldReference.foundIn(name) != OldReference.Found.NONE
					|| !PlaceholderText.positionsIn(name).isEmpty()) {
				removedAFilledName = true;
				return;
			}
			List<Object> values = pairs.stream()
				.map(RequestConversion::queryValueOf)
				.collect(Collectors.toCollection(ArrayList::new));
			if (values.contains(ValueConversion.PAGING)) {
				removed(QUERY, name);
			}
			else {
				query.put(name, values.size() == 1 ? values.getFirst() : values);
			}
		});
		if (!query.isEmpty()) {
			request.put(QUERY, query);
		}
	}

	private static @Nullable Object queryValueOf(OldQuery.Pair pair) {
		Object value = ValueConversion.whole(pair.value());
		// The old engine sends the braces as a text. As a placeholder, they would send a value of the connector.
		return value != ValueConversion.PAGING && hasAnEncodedPlaceholder(pair)
				? StopScript.field("a text with an encoded brace", null) : value;
	}

	private static boolean hasAnEncodedPlaceholder(OldQuery.Pair pair) {
		Map<String, Long> old = countsOfPlaceholders(pair.oldValue());
		return countsOfPlaceholders(pair.value()).entrySet()
			.stream()
			.anyMatch(placeholder -> placeholder.getValue() > old.getOrDefault(placeholder.getKey(), 0L));
	}

	private static Map<String, Long> countsOfPlaceholders(String text) {
		return PlaceholderText.positionsIn(text)
			.stream()
			.filter(i -> text.charAt(i) == '{')
			.mapToObj(start -> text.substring(start, text.indexOf('}', start) + 1))
			.collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
	}

	private void header() {
		Object header = old.get(HEADER);
		if (header instanceof Map<?, ?> values && !ValueConversion.isMarked(values)) {
			Map<String, Object> converted = new LinkedHashMap<>();
			values.forEach((name, value) -> {
				Object result = ValueConversion.whole(value);
				if (result == ValueConversion.PAGING) {
					removed(HEADER, (String) name);
				}
				else {
					converted.put((String) name, result);
				}
			});
			request.put(HEADER, converted);
		}
		// A save refuses a script in place of all headers, so that no old text of this header stays.
		else if (header != null) {
			request.put(HEADER, StopScript.field("a header without a conversion rule", null));
		}
	}

	private void body() {
		Object body = old.get(BODY);
		if (body instanceof Map<?, ?> object) {
			if (object.get(FIELDS) != null) {
				request.put(BODY, converted(object));
			}
		}
		else if (body != null) {
			request.put(BODY, StopScript.field(BODY_WITHOUT_A_RULE, null));
		}
	}

	private @Nullable Object converted(Map<?, ?> body) {
		Object format = body.get("format");
		if ("xml".equals(format)) {
			return StopScript.field("an XML body", null);
		}
		Object type = body.get("type");
		if ((type == null || "object".equals(type)) && body.get(FIELDS) instanceof Map<?, ?> fields
				&& isFormatOfTheHeader(format)) {
			return ValueConversion.fields(fields, bound, List.of(REQUEST, BODY), removedParts);
		}
		return StopScript.field(BODY_WITHOUT_A_RULE, null);
	}

	/// The old header `Content-Type` and the format of the body must give the same format.
	private boolean isFormatOfTheHeader(@Nullable Object format) {
		List<Object> contentTypes = contentTypes();
		if ("json".equals(format)) {
			return contentTypes.stream()
				.allMatch(type -> type == null || "".equals(type) || isOfKind(type, BodyKind.JSON));
		}
		return "x-www-form-urlencoded".equals(format) && !contentTypes.isEmpty()
				&& contentTypes.stream().allMatch(type -> isOfKind(type, BodyKind.FORM));
	}

	private List<Object> contentTypes() {
		if (!(old.get(HEADER) instanceof Map<?, ?> header)) {
			return List.of();
		}
		return header.entrySet()
			.stream()
			.filter(entry -> "Content-Type".equalsIgnoreCase(((String) entry.getKey()).strip()))
			.<Object>map(Map.Entry::getValue)
			.toList();
	}

	private static boolean isOfKind(@Nullable Object contentType, BodyKind kind) {
		return contentType instanceof String text && BodyKind.of(text).filter(kind::equals).isPresent();
	}

	private void removed(String part, String name) {
		removedParts.accept(List.of(REQUEST, part, name));
	}

}
