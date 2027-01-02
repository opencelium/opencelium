package io.opencelium.core.workflow.legacy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.jspecify.annotations.Nullable;

import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.invoker.PlaceholderText;
import io.opencelium.core.invoker.names.OldQuery;
import io.opencelium.core.workflow.rules.OpenPlaceCause;
import io.opencelium.core.workflow.rules.WorkflowRules;
import io.opencelium.execution.reference.WorkflowReference;
import io.opencelium.execution.request.RequestUrl;

/// Converts the old request of 1 method into the fields `method`, `url` and `request` of its node. 1 object is for 1
/// method.
final class RequestConversion {

	private static final String METHOD = "method";

	private static final String URL = "url";

	private static final String ENDPOINT = "endpoint";

	private static final String REQUEST = "request";

	private static final String QUERY = "query";

	static final String HEADER = "header";

	private static final String BODY = "body";

	private static final String FIELDS = "fields";

	private final Map<?, ?> old;

	private final FieldBindings.@Nullable Target bound;

	private final Consumer<List<String>> removedParts;

	private final BiConsumer<List<String>, Object> filledNames;

	private final ReferenceConversion references;

	private final ResultSize size;

	private final NodeLines nodeLines;

	private final Map<String, Object> request = new LinkedHashMap<>();

	/// `removedParts` gets the path below the node of each removed part. The list is correct only during the call.
	/// `filledNames` gets the path and the old texts of each query parameter with a reference or a placeholder in its
	/// name: the node does not get it, and no stop script can stand in a name.
	RequestConversion(Map<?, ?> old, FieldBindings.@Nullable Target bound, Consumer<List<String>> removedParts,
			BiConsumer<List<String>, Object> filledNames, ReferenceConversion references) {
		this.old = old;
		this.bound = bound;
		this.removedParts = removedParts;
		this.filledNames = filledNames;
		this.references = references;
		this.size = references.size();
		this.nodeLines = references.nodeLines();
	}

	/// False when the node gets no `method` or no `url`: a stop script then takes its place.
	static boolean givesMethodAndUrl(Map<?, ?> old) {
		return old.get(METHOD) instanceof String && endpointOf(old) != null;
	}

	/// The text of the URL, or the object with code or an expression that a stop script replaces. Null for each other
	/// form, and the node then gets no `url`.
	private static @Nullable Object endpointOf(Map<?, ?> old) {
		Object endpoint = old.get(ENDPOINT);
		boolean hasAForm = endpoint instanceof String
				|| endpoint instanceof Map<?, ?> object && ValueConversion.isMarked(object);
		return hasAForm ? endpoint : null;
	}

	void writeTo(Map<String, Object> node) {
		if (old.get(METHOD) instanceof String method) {
			node.put(METHOD, size.add(method));
		}
		urlAndQuery(node);
		header();
		body();
		if (!request.isEmpty()) {
			node.put(REQUEST, request);
		}
	}

	private void urlAndQuery(Map<String, Object> node) {
		Object endpoint = endpointOf(old);
		if (endpoint instanceof String text) {
			String url = text.strip();
			int queryStart = OldQuery.startOf(url);
			node.put(URL, size.add(urlOf(queryStart < 0 ? url : url.substring(0, queryStart))));
			if (queryStart >= 0) {
				query(url.substring(queryStart + 1));
			}
		}
		else if (endpoint != null) {
			node.put(URL, size.add(nodeLines.stopScript(OpenPlaceCause.OTHER, null, endpoint)));
		}
	}

	private Object urlOf(String address) {
		// No part of a path can be removed, because the request would go to another URL.
		if (ValueConversion.isPaging(address)) {
			return nodeLines.stopScript(references.firstCause(OpenPlaceCause.OTHER, OldReference.readText(address)),
					null, address);
		}
		try {
			return nodeLines.keep(withEscapedColons(references.textOf(address, true)), address);
		}
		catch (NoRuleException _) {
			return StopScript.ofAReference(address, references);
		}
	}

	/// A colon in the path starts a path parameter, but not in braces.
	private static String withEscapedColons(String url) {
		int i = RequestUrl.endOfHost(url);
		StringBuilder escaped = new StringBuilder(url.substring(0, i));
		while (i < url.length()) {
			char character = url.charAt(i);
			int end = i + 1;
			if (character == '{') {
				// A reference can have braces in it, and a name with a colon.
				boolean reference = url.startsWith(WorkflowRules.REFERENCE_START, i)
						&& !url.startsWith(WorkflowRules.ESCAPED_REFERENCE_START, i);
				int after = reference ? WorkflowReference.endOf(url, i) : url.indexOf('}', i) + 1;
				end = after <= 0 ? url.length() : after;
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
		Set<String> paged = namesWithAPagingValue(text);
		paged.forEach(name -> removed(QUERY, name));
		Map<String, List<Object>> parameters = new LinkedHashMap<>();
		// 1 pair at a time, so that a query whose values grow too large stops early.
		OldQuery.streamOf(text).filter(pair -> !paged.contains(pair.name())).forEach(pair -> {
			if (isFilled(pair.name())) {
				filledNames.accept(List.of(REQUEST, QUERY, pair.name()), List.of(pair.name(), pair.oldValue()));
				return;
			}
			parameters.computeIfAbsent(pair.name(), name -> {
				size.add(name);
				return new ArrayList<>();
			}).add(queryValueOf(pair));
		});
		Map<String, Object> query = new LinkedHashMap<>();
		parameters.forEach((name, values) -> query.put(name, values.size() == 1 ? values.getFirst() : values));
		if (!query.isEmpty()) {
			request.put(QUERY, query);
		}
	}

	/// A paging value has an `@`, which a query can also have percent-encoded.
	private static Set<String> namesWithAPagingValue(String query) {
		if (query.indexOf('@') < 0 && query.indexOf('%') < 0) {
			return Set.of();
		}
		return OldQuery.streamOf(query)
			.filter(pair -> ValueConversion.isPaging(pair.name())
					|| !isFilled(pair.name()) && ValueConversion.isPaging(valueOf(pair)))
			.map(OldQuery.Pair::name)
			.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	/// The old engine filled the full URL, but a run sends a name as it is.
	private static boolean isFilled(String name) {
		return OldReference.foundIn(name) != OldReference.Found.NONE || !PlaceholderText.positionsIn(name).isEmpty();
	}

	private @Nullable Object queryValueOf(OldQuery.Pair pair) {
		String value = valueOf(pair);
		return hasAnEncodedReferenceOrBrace(pair.oldValue(), value)
				? size.add(nodeLines.stopScript(
						references.firstCause(OpenPlaceCause.OTHER, OldReference.readText(pair.oldValue())), null,
						pair.oldValue()))
				: ValueConversion.whole(value, references);
	}

	/// The old engine fills the URL, and the text is decoded after that. A `{%` is no correct sequence, so a decoding
	/// of the full value would keep the texts around it encoded.
	private static String valueOf(OldQuery.Pair pair) {
		return OldReference.withTextsAround(pair.oldValue(), OldQuery::decodedOrOld);
	}

	/// The old engine sends an encoded reference or brace as a text. In a workflow, it would give a value of the run or
	/// of the connector.
	private static boolean hasAnEncodedReferenceOrBrace(String oldValue, String value) {
		return oldValue.indexOf('%') >= 0 && (!OldReference.textsIn(value).equals(OldReference.textsIn(oldValue))
				|| hasAnEncodedPlaceholder(oldValue, value));
	}

	private static boolean hasAnEncodedPlaceholder(String oldValue, String value) {
		Map<String, Long> old = countsOfPlaceholders(oldValue);
		return countsOfPlaceholders(value).entrySet()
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
				Object result = ValueConversion.whole(value, references);
				if (result == ValueConversion.PAGING) {
					removed(HEADER, (String) name);
				}
				else {
					converted.put(size.add((String) name), result);
				}
			});
			request.put(HEADER, converted);
		}
		// A save refuses a script in place of all headers, so that no old text of this header stays.
		else if (header != null) {
			request.put(HEADER, size.add(nodeLines.stopScript(OpenPlaceCause.OTHER, null, header)));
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
			request.put(BODY, stopScriptOfTheBody(OpenPlaceCause.OTHER, body));
		}
	}

	private @Nullable Object converted(Map<?, ?> body) {
		Object format = body.get("format");
		if (OldStep.isXml(body)) {
			return stopScriptOfTheBody(OpenPlaceCause.XML_REQUEST, body);
		}
		Object type = body.get("type");
		if ((type == null || "object".equals(type)) && body.get(FIELDS) instanceof Map<?, ?> fields
				&& isFormatOfTheHeader(format)) {
			return ValueConversion.fields(fields, bound, List.of(REQUEST, BODY), removedParts, references);
		}
		return stopScriptOfTheBody(OpenPlaceCause.OTHER, body);
	}

	private Object stopScriptOfTheBody(OpenPlaceCause cause, Object body) {
		return size.add(nodeLines.stopScript(cause, null, FieldBindings.withBindings(body, bound)));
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
