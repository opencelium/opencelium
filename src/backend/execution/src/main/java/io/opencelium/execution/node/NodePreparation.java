package io.opencelium.execution.node;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import io.opencelium.common.invoker.BodyKind;
import io.opencelium.common.workflow.NodeType;
import io.opencelium.execution.path.RunJson;
import io.opencelium.execution.request.NodeBodyFormat;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestHeaders;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestNodeAddress;
import io.opencelium.execution.request.RequestUrl;

/**
 * Makes the request of 1 {@code request} node whose URL, headers and JSON body are fixed. It refuses each part that needs
 * a value of the run or another writer, and each part that the HTTP client does not send, so that no incorrect request
 * goes out. A refusal names only the field of the part and the alias, because a value of the node can be a credential.
 */
final class NodePreparation {

	private static final String TYPE = "type";

	private static final String METHOD = "method";

	private static final String URL = "url";

	private static final String CONTENT_TYPE_FIELD = "contentType";

	private static final String REQUEST = "request";

	private static final String PATH = "path";

	private static final String QUERY = "query";

	private static final String HEADER = "header";

	private static final String BODY = "body";

	private static final String CONTENT_TYPE = "Content-Type";

	/** The HTTP methods that an operation of an invoker can have too. */
	private static final Set<String> METHODS = Set.of("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD", "OPTIONS");

	/** The start of each reference, and also of the escape for a text with these 2 characters. */
	private static final String REFERENCE_START = "{#";

	/** The start of each key that has a meaning for OpenCelium, for example of {@code $oc_expr} for an expression. */
	private static final String MARKER_START = "$oc_";

	/** A {@code request} node has no connector that gives a time limit. */
	private static final Duration TIME_LIMIT = Duration.ofSeconds(30);

	private final NodeInput input;

	private NodePreparation(NodeInput input) {
		this.input = input;
	}

	/**
	 * @return the node for each of its executions
	 * @throws IllegalArgumentException as {@link NodeAction#prepare} describes it
	 */
	static PreparedNode of(NodeInput input) {
		return new NodePreparation(input).prepared();
	}

	private PreparedNode prepared() {
		Map<String, ?> node = input.node();
		if (!(node.get(TYPE) instanceof String type) || NodeType.of(type).filter(NodeType.REQUEST::equals).isEmpty()) {
			throw refusal(TYPE);
		}
		if (!(node.get(METHOD) instanceof String method) || !METHODS.contains(method)) {
			throw refusal(METHOD);
		}
		URI uri = uriOf(node.get(URL));
		Map<String, ?> request = objectAt(node, REQUEST);
		refuseParameters(uri, request);
		String contentType = contentTypeOf(node);
		Map<String, String> headers = headersOf(request);
		String body = request.containsKey(BODY) ? bodyOf(request.get(BODY), contentType, headers) : null;
		return new PreparedNode(input.alias(), input.path(), new PreparedRequest(method, uri, headers, body),
				new RequestLimits(TIME_LIMIT, true, input.limits().maxResponseBytes()));
	}

	/**
	 * The URL goes out as it is, so each of its characters must be permitted in a URL. The syntax of a URL has no opening
	 * brace, so a URL with a reference is refused too. The HTTP client sends no request to a URL with a username or a
	 * password.
	 */
	private URI uriOf(Object url) {
		if (url instanceof String text && StandardCharsets.US_ASCII.newEncoder().canEncode(text)
				&& RequestNodeAddress.of(text).isPresent()) {
			try {
				URI uri = new URI(text);
				if (uri.getRawUserInfo() == null) {
					return uri;
				}
			}
			catch (URISyntaxException notAUrl) {
				// The exception is not kept: its message has the URL.
			}
		}
		throw refusal(URL);
	}

	/** A {@code :name} in the path of the URL is a path parameter, also without a value in the node. */
	private void refuseParameters(URI uri, Map<String, ?> request) {
		if (!objectAt(request, REQUEST, PATH).isEmpty() || !RequestUrl.pathNames(uri.toString()).isEmpty()) {
			throw refusal(REQUEST, PATH);
		}
		if (!objectAt(request, REQUEST, QUERY).isEmpty()) {
			throw refusal(REQUEST, QUERY);
		}
	}

	/** @return the field {@code contentType}; {@code null} for a node without it */
	private String contentTypeOf(Map<String, ?> node) {
		if (!node.containsKey(CONTENT_TYPE_FIELD)) {
			return null;
		}
		if (node.get(CONTENT_TYPE_FIELD) instanceof String text && !text.contains(REFERENCE_START)) {
			return text;
		}
		throw refusal(CONTENT_TYPE_FIELD);
	}

	/**
	 * The headers that go out. A header that the HTTP client writes itself has no effect. A header name is not
	 * case-sensitive, and the request client sends only 1 header of a name, so a second one is refused.
	 *
	 * @return the headers by name; a look-up of a name is not case-sensitive
	 */
	private Map<String, String> headersOf(Map<String, ?> request) {
		Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		objectAt(request, REQUEST, HEADER).forEach((name, value) -> {
			if (RequestHeaders.isWrittenByTheHttpClient(name)) {
				return;
			}
			if (!(value instanceof String text) || text.contains(REFERENCE_START)
					|| !RequestHeaders.isCorrect(name, text) || headers.put(name, text) != null) {
				throw refusal(REQUEST, HEADER);
			}
		});
		return headers;
	}

	/**
	 * Gives the JSON text of the body, and adds the media type that counts to the headers when they have no header
	 * {@code Content-Type}. The writer refuses a value with very many levels, so {@link #isFixed} gets no such value.
	 */
	private String bodyOf(Object value, String contentType, Map<String, String> headers) {
		String header = headers.get(CONTENT_TYPE);
		NodeBodyFormat format = NodeBodyFormat.of(contentType, header);
		if (format.kind() != BodyKind.JSON) {
			throw refusal(REQUEST, BODY);
		}
		String sent = header == null ? format.mediaType() : header;
		if (!RequestHeaders.isMediaTypeOfABody(sent)) {
			throw header == null ? refusal(CONTENT_TYPE_FIELD) : refusal(REQUEST, HEADER);
		}
		headers.put(CONTENT_TYPE, sent);
		return RunJson.textOf(value).filter(_ -> isFixed(value)).orElseThrow(() -> refusal(REQUEST, BODY));
	}

	/**
	 * Tells if the body needs no value of the run. A name in an object goes out as it is, so a reference in it is only a
	 * text. The method calls itself for each level.
	 */
	private static boolean isFixed(Object value) {
		if (value instanceof String text) {
			return !text.contains(REFERENCE_START);
		}
		if (value instanceof Map<?, ?> object && hasMarker(object)) {
			return false;
		}
		Collection<?> parts = switch (value) {
			case Map<?, ?> object -> object.values();
			case List<?> array -> array;
			case null, default -> List.of();
		};
		for (Object part : parts) {
			if (!isFixed(part)) {
				return false;
			}
		}
		return true;
	}

	private static boolean hasMarker(Map<?, ?> object) {
		return object.keySet().stream().anyMatch(name -> ((String) name).startsWith(MARKER_START));
	}

	/**
	 * @param object the node, or an object in it
	 * @param field  the names from the node to a field of the object
	 * @return the object in the field; empty when the field is missing. An expression in its place is refused.
	 */
	@SuppressWarnings("unchecked")
	private Map<String, ?> objectAt(Map<String, ?> object, String... field) {
		String name = field[field.length - 1];
		if (!object.containsKey(name)) {
			return Map.of();
		}
		if (object.get(name) instanceof Map<?, ?> value && !hasMarker(value)) {
			return (Map<String, ?>) value;
		}
		throw refusal(field);
	}

	/** @param field the names from the node to the field that the engine cannot send */
	private IllegalArgumentException refusal(String... field) {
		return new IllegalArgumentException("The engine cannot send the field " + String.join(".", field)
				+ " of the node " + input.alias() + ".");
	}

}
