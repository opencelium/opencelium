package io.opencelium.execution.node;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.Operation;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.request.NodeUrlText;

/**
 * The fields of 1 {@code request} node or {@code operation} node whose values are in the workflow and in the connector of
 * the node. The class refuses a node with a part that needs a value of the run, and a node in which it cannot find the
 * fields, so that no incorrect request goes out. It does not examine if a value is correct. A refusal names only the field
 * of the part and the alias, because a value of the node can be a credential.
 * <p>
 * The fields of an {@code operation} node are a copy, because each execution of the node reads them. The object does not
 * change: a method gives the fields of a page of a list as a new object.
 */
final class FixedFields {

	private static final String TYPE = "type";

	private static final String CONNECTOR = "connector";

	private static final String OPERATION = "operation";

	private static final String METHOD = "method";

	private static final String URL = "url";

	private static final String CONTENT_TYPE = "contentType";

	private static final String REQUEST = "request";

	private static final String BODY = "body";

	/** The start of each reference, and also of the escape for a text with these 2 characters. */
	private static final String REFERENCE_START = "{#";

	/** The start of each key that has a meaning for OpenCelium, for example of {@code $oc_expr} for an expression. */
	private static final String MARKER_START = "$oc_";

	private final String alias;

	private final boolean operation;

	/** The placeholders of the items of the connector; a {@code request} node has none. */
	private final Placeholders placeholders;

	/** {@code null} for an operation without a pagination, and for a {@code request} node. */
	private final NodePagination pagination;

	private final Map<String, ?> node;

	/** The URL; {@code null} when the field is no text. */
	private final NodeUrlText urlText;

	private final Map<String, ?> request;

	private final Map<String, ?> path;

	private final Map<String, ?> query;

	private final NodeHeaders headers;

	/** @throws IllegalArgumentException as {@link NodeAction#prepare} describes it */
	FixedFields(NodeInput input) {
		alias = input.alias();
		operation = isAnOperation(input.node().get(TYPE));
		Set<String> items = operation ? itemsOf(input.connector()) : Set.of();
		placeholders = new Placeholders(items);
		pagination = operation ? paginationOf(input.connector().operation()) : null;
		node = operation ? JsonCopy.of(input.node()) : input.node();
		refuseUnlessFixed(node.get(URL), URL);
		refuseUnlessFixed(node.get(CONTENT_TYPE), CONTENT_TYPE);
		request = objectAt(node, REQUEST, REQUEST);
		path = partOfTheRequest("path");
		urlText = !(node.get(URL) instanceof String url) ? null
				: operation ? NodeUrlText.ofOperationNode(url, items) : NodeUrlText.ofRequestNode(url);
		if (urlText != null && !urlText.pathNames().equals(path.keySet())) {
			throw refusal("request.path");
		}
		refuseUnlessFixed(path, "request.path");
		query = partOfTheRequest("query");
		refuseUnlessFixed(query, "request.query");
		// The other headers have no effect, so their values are not necessary.
		headers = new NodeHeaders(partOfTheRequest("header"));
		headers.values().forEach(value -> refuseUnlessFixed(value, "request.header"));
		refuseUnlessFixed(request.get(BODY), "request.body");
	}

	/** The same fields with other parameters, other headers or another body. */
	private FixedFields(FixedFields other, Map<String, ?> path, Map<String, ?> query, NodeHeaders headers,
			Map<String, ?> request) {
		alias = other.alias;
		operation = other.operation;
		placeholders = other.placeholders;
		pagination = other.pagination;
		node = other.node;
		urlText = other.urlText;
		this.path = path;
		this.query = query;
		this.headers = headers;
		this.request = request;
	}

	private boolean isAnOperation(Object type) {
		return switch (type instanceof String text ? NodeType.of(text).orElse(null) : null) {
			case OPERATION -> true;
			case REQUEST -> false;
			case IF, LOOP, PARALLEL -> throw refusal(TYPE);
			case null -> throw refusal(TYPE);
		};
	}

	/** @return the name of each item of the connector */
	private Set<String> itemsOf(NodeConnector connector) {
		if (connector == null) {
			throw refusal(CONNECTOR);
		}
		return connector.config().stream().map(ConfigItem::name).collect(Collectors.toUnmodifiableSet());
	}

	private NodePagination paginationOf(Operation ofTheInvoker) {
		return ofTheInvoker == null || ofTheInvoker.pagination() == null ? null
				: NodePagination.of(ofTheInvoker).orElseThrow(() -> refusal(OPERATION));
	}

	/** @return {@code true} for an {@code operation} node, {@code false} for a {@code request} node */
	boolean areOfAnOperation() {
		return operation;
	}

	/** @return the pagination of the operation; empty for a node whose request gives 1 response */
	Optional<NodePagination> pagination() {
		return Optional.ofNullable(pagination);
	}

	/** @return the place that gets the value of each page; empty for a node without such a place */
	Optional<PageTarget> pageTarget() {
		return pagination().flatMap(NodePagination::target);
	}

	/** @return the fields for a request whose URL already has its path and its query */
	FixedFields withoutUrlParameters() {
		return new FixedFields(this, Map.of(), Map.of(), headers, request);
	}

	/** @param changed the value of each query parameter by name */
	FixedFields withQuery(Map<String, ?> changed) {
		return new FixedFields(this, path, changed, headers, request);
	}

	FixedFields withHeaders(NodeHeaders changed) {
		return new FixedFields(this, path, query, changed, request);
	}

	/** @param changed the JSON value of the body */
	FixedFields withBody(Object changed) {
		Map<String, Object> withTheBody = new LinkedHashMap<>(request);
		withTheBody.put(BODY, changed);
		return new FixedFields(this, path, query, headers, withTheBody);
	}

	/** @return the placeholders that the values of the node can have */
	Placeholders placeholders() {
		return placeholders;
	}

	/**
	 * @return the name of each item that a value of the request names, in the order of the fields. A value that does not go
	 *         out names none: the fragment of the URL and a path parameter that only the fragment has, {@code contentType}
	 *         without a body, and a header that the HTTP client writes itself.
	 */
	Set<String> itemNames() {
		Set<String> names = new LinkedHashSet<>();
		if (urlText != null) {
			names.addAll(urlText.itemNames());
		}
		if (hasBody()) {
			names.addAll(placeholders.namesIn(contentType()));
		}
		Set<String> namesOfThePath = urlText == null ? Set.of() : urlText.pathCopies().keySet();
		path.forEach((name, value) -> {
			if (namesOfThePath.contains(name)) {
				names.addAll(placeholders.namesIn(value));
			}
		});
		query.values().forEach(value -> names.addAll(placeholders.namesIn(value)));
		headers.values().forEach(value -> names.addAll(placeholders.namesIn(value)));
		names.addAll(placeholders.namesIn(body()));
		return names;
	}

	Object method() {
		return node.get(METHOD);
	}

	Object url() {
		return node.get(URL);
	}

	/** @return the URL as a text of the node; empty when the field has another JSON type */
	Optional<NodeUrlText> urlText() {
		return Optional.ofNullable(urlText);
	}

	boolean hasContentType() {
		return node.containsKey(CONTENT_TYPE);
	}

	Object contentType() {
		return node.get(CONTENT_TYPE);
	}

	/**
	 * @return the value of each path parameter by name; when the URL is a text, its {@code :name} parts have the same names
	 */
	Map<String, ?> path() {
		return path;
	}

	Map<String, ?> query() {
		return query;
	}

	NodeHeaders headers() {
		return headers;
	}

	/** @return {@code true} also for the body {@code null}, which is a JSON value */
	boolean hasBody() {
		return request.containsKey(BODY);
	}

	Object body() {
		return request.get(BODY);
	}

	private Map<String, ?> partOfTheRequest(String name) {
		return objectAt(request, name, REQUEST + "." + name);
	}

	/**
	 * @param field the names from the node to the object, with a point between them
	 * @return the object with this name; empty when it is missing. An expression in its place is refused.
	 */
	@SuppressWarnings("unchecked")
	private Map<String, ?> objectAt(Map<String, ?> parent, String name, String field) {
		if (!parent.containsKey(name)) {
			return Map.of();
		}
		if (parent.get(name) instanceof Map<?, ?> object && !hasMarker(object)) {
			return (Map<String, ?>) object;
		}
		throw refusal(field);
	}

	private void refuseUnlessFixed(Object value, String field) {
		if (!isFixed(value)) {
			throw refusal(field);
		}
	}

	/**
	 * Tells if no text in the value has a reference and no object in it has a marker. A name in an object goes out as it
	 * is, so a reference in it is only a text. The method does not call itself, because a value can have very many levels.
	 */
	private static boolean isFixed(Object value) {
		Deque<Collection<?>> open = new ArrayDeque<>();
		open.push(Collections.singletonList(value));
		while (!open.isEmpty()) {
			for (Object part : open.pop()) {
				switch (part) {
					case String text when text.contains(REFERENCE_START) -> {
						return false;
					}
					case Map<?, ?> object when hasMarker(object) -> {
						return false;
					}
					case Map<?, ?> object -> open.push(object.values());
					case List<?> list -> open.push(list);
					case null, default -> {
						// Another value holds no part of its own.
					}
				}
			}
		}
		return true;
	}

	private static boolean hasMarker(Map<?, ?> object) {
		return object.keySet().stream().anyMatch(name -> ((String) name).startsWith(MARKER_START));
	}

	/** @param field the names from the node to the part that the action cannot examine, with a point between them */
	private IllegalArgumentException refusal(String field) {
		return new IllegalArgumentException("The engine cannot send the field " + field + " of the node " + alias + ".");
	}

}
