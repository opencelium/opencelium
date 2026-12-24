package io.opencelium.execution.node;

import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.request.RequestHeaders;
import io.opencelium.execution.request.RequestNodeUrl;

/**
 * The fields of 1 {@code request} node whose values are all in the workflow. The class refuses a node with a part that
 * needs a value of the run or of a connector, and a node in which it cannot find the fields, so that no incorrect request
 * goes out. It does not examine if a value is correct. A refusal names only the field of the part and the alias, because
 * a value of the node can be a credential.
 */
final class FixedFields {

	private static final String TYPE = "type";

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

	private final Map<String, ?> node;

	private final Map<String, ?> request;

	private final Map<String, ?> path;

	private final Map<String, ?> query;

	private final Map<String, ?> header;

	/** @throws IllegalArgumentException as {@link NodeAction#prepare} describes it */
	FixedFields(NodeInput input) {
		alias = input.alias();
		node = input.node();
		if (!(node.get(TYPE) instanceof String type) || NodeType.of(type).filter(NodeType.REQUEST::equals).isEmpty()) {
			throw refusal(TYPE);
		}
		refuseUnlessFixed(node.get(URL), URL);
		refuseUnlessFixed(node.get(CONTENT_TYPE), CONTENT_TYPE);
		request = objectAt(node, REQUEST, REQUEST);
		path = partOfTheRequest("path");
		if (node.get(URL) instanceof String url && !RequestNodeUrl.pathNames(url).equals(path.keySet())) {
			throw refusal("request.path");
		}
		refuseUnlessFixed(path, "request.path");
		query = partOfTheRequest("query");
		refuseUnlessFixed(query, "request.query");
		header = partOfTheRequest("header");
		header.forEach((name, value) -> {
			// Such a header has no effect, so its value is not necessary.
			if (!RequestHeaders.isWrittenByTheHttpClient(name)) {
				refuseUnlessFixed(value, "request.header");
			}
		});
		refuseUnlessFixed(request.get(BODY), "request.body");
	}

	Object method() {
		return node.get(METHOD);
	}

	Object url() {
		return node.get(URL);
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

	Map<String, ?> header() {
		return header;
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
