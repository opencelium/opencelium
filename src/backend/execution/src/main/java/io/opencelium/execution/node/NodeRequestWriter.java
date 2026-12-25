package io.opencelium.execution.node;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.web.util.UriUtils;

import io.opencelium.execution.request.NodeBodyFormat;
import io.opencelium.execution.request.NodeUrlText;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestHeaders;
import io.opencelium.execution.request.RequestNodeUrl;

/**
 * Examines the fields of 1 node and makes its request. For an {@code operation} node, the caller examines the URL with
 * {@link NodeUrl}, and then the start value of a list, between {@link #method} and {@link #request}, because the order of
 * the calls is the order of the errors. The work stops when the errors are complete.
 */
final class NodeRequestWriter {

	/** A server reads each of these parts of a path as another path, and not as the value of a parameter. */
	private static final Set<String> NO_PARTS_OF_A_PATH = Set.of("", ".", "..");

	private final NodeFields fields;

	private final NodeTexts texts;

	private final NodeErrors errors;

	private final RequestSize size;

	/**
	 * @param fields the fields of the node
	 * @param texts  gives the values of the run and the text of each field; an open field is not examined
	 * @param errors gets the error of each incorrect field
	 */
	NodeRequestWriter(NodeFields fields, NodeTexts texts, NodeErrors errors) {
		this.fields = fields;
		this.texts = texts;
		this.errors = errors;
		this.size = new RequestSize(errors);
	}

	/**
	 * Examines each field of a {@code request} node, which has no connector and no list.
	 *
	 * @return the request; empty when the node has an error or an open field
	 */
	static Optional<PreparedRequest> ofRequestNode(NodeFields fields, NodeTexts texts, NodeErrors errors) {
		Optional<String> method = method(fields, errors);
		NodeFields filled = NodeUrl.filled(fields, texts);
		Optional<RequestNodeUrl> url = NodeUrl.ofRequestNode(filled, errors);
		return new NodeRequestWriter(filled, texts, errors).request(method,
				texts.areOpenIn(fields) ? Optional.empty() : url);
	}

	/** @return the method of the node; empty for an incorrect one */
	static Optional<String> method(NodeFields fields, NodeErrors errors) {
		if (!(fields.method() instanceof String method)) {
			errors.methodWithoutText();
			return Optional.empty();
		}
		if (!RequestHeaders.isPermittedMethod(method)) {
			errors.incorrectMethod();
			return Optional.empty();
		}
		return Optional.of(method);
	}

	/**
	 * Examines each field after the URL.
	 *
	 * @param method the method that {@link #method} gave
	 * @param url    the URL with its address
	 * @return the request; empty when the node has an error or an argument is empty
	 */
	Optional<PreparedRequest> request(Optional<String> method, Optional<RequestNodeUrl> url) {
		NodeHeaders nodeHeaders = fields.headers().withTheMediaTypeOfTheRun(texts);
		Optional<NodeBodyFormat> format = format(nodeHeaders);
		Map<String, String> path = path();
		String query = TextPairs.ofQuery(fields.query(), texts, errors, size);
		boolean unknownInTheHeader = format.filter(found -> isUnknown(found, NodeBodyFormat.Source.HEADER)).isPresent();
		Map<String, String> headers = nodeHeaders.texts(unknownInTheHeader, texts, errors, size);
		Optional<String> body = errors.areComplete() ? Optional.empty() : body(format);
		if (!errors.isEmpty() || method.isEmpty() || url.isEmpty()) {
			return Optional.empty();
		}
		format.ifPresent(found -> headers.putIfAbsent(NodeHeaders.CONTENT_TYPE, found.mediaType()));
		return Optional.of(new PreparedRequest(method.get(), url.get().with(path, query), headers, body.orElse(null)));
	}

	/**
	 * The format of the body. The field {@code contentType} gets its error here, and the header {@code Content-Type} gets
	 * its error with the other headers.
	 *
	 * @return the format, also one that a node cannot send; empty for a node without a body, because its media type has no
	 *         effect, and when an open field gives the format
	 */
	private Optional<NodeBodyFormat> format(NodeHeaders headers) {
		if (!fields.hasBody()) {
			if (fields.hasContentType()) {
				texts.withPlaceholders(fields.contentType(), NodeField.CONTENT_TYPE);
			}
			return Optional.empty();
		}
		Object given = texts.given(fields.contentType(), NodeField.CONTENT_TYPE);
		Optional<String> contentType = fields.hasContentType() ? texts.of(given, NodeField.CONTENT_TYPE)
				: Optional.empty();
		if (contentType.isEmpty() && texts.areOpen(given)) {
			if (!headers.haveAMediaType()) {
				size.add(NodeField.CONTENT_TYPE, texts.charactersOfTheRunIn(given));
			}
			return Optional.empty();
		}
		NodeBodyFormat format = NodeBodyFormat.of(contentType.orElse(null), headers.mediaType(texts));
		if (format.source() != NodeBodyFormat.Source.FIELD && headers.haveAnOpenMediaType(texts)) {
			return Optional.empty();
		}
		if (isUnknown(format, NodeBodyFormat.Source.FIELD)) {
			errors.unknownFormat(NodeField.CONTENT_TYPE);
		}
		else if (!headers.haveAMediaType() && !RequestHeaders.isValue(format.mediaType())) {
			errors.incorrectCharacter(NodeField.CONTENT_TYPE);
		}
		else if (!headers.haveAMediaType() && format.source() == NodeBodyFormat.Source.FIELD) {
			// The field goes out as a header, so it counts as the other headers do.
			size.add(NodeField.CONTENT_TYPE, (long) NodeHeaders.CONTENT_TYPE.length() + format.mediaType().length());
		}
		return Optional.of(format);
	}

	/** @param format the format that {@link #format} gave. Without one, only the values of the run are examined. */
	private Optional<String> body(Optional<NodeBodyFormat> format) {
		return format.isPresent() ? NodeBodyText.of(format.get().kind(), fields, texts, errors, size)
				: NodeBodyText.ofAnUnknownFormat(fields.body(), texts);
	}

	/** @return {@code true} when this field of the node gives the format, and a node cannot send the format */
	private static boolean isUnknown(NodeBodyFormat format, NodeBodyFormat.Source source) {
		return format.source() == source && !NodeBodyText.isPossible(format.kind());
	}

	/** @return the text of each correct path parameter by name, encoded as 1 part of a path */
	private Map<String, String> path() {
		Map<String, Integer> copies = fields.urlText().map(NodeUrlText::pathCopies).orElse(Map.of());
		Map<String, String> encoded = new HashMap<>();
		for (Map.Entry<String, ?> parameter : fields.path().entrySet()) {
			if (errors.areComplete()) {
				break;
			}
			String name = parameter.getKey();
			NodeField field = NodeField.pathParameter(name);
			Object given = texts.given(parameter.getValue(), field);
			Optional<String> value;
			if (copies.containsKey(name)) {
				size.add(field, texts.charactersOfTheRunIn(given) * copies.get(name));
				value = texts.of(given, field);
			}
			else {
				// Only the fragment of the URL has the name, so it does not go out, and an item for it can be without a value.
				value = texts.withPlaceholders(given, field);
			}
			// The node keeps the text of a name in the fragment too, so it counts 1 time.
			value.filter(text -> isPartOfAPath(field, text))
				.map(text -> UriUtils.encode(text, StandardCharsets.UTF_8))
				.filter(text -> size.add(field, (long) text.length() * copies.getOrDefault(name, 1)))
				.ifPresent(text -> encoded.put(name, text));
		}
		return encoded;
	}

	/** @return {@code false} when the text would change the path; its field then has its error */
	private boolean isPartOfAPath(NodeField field, String text) {
		if (NO_PARTS_OF_A_PATH.contains(text)) {
			errors.noPartOfAPath(field);
			return false;
		}
		return true;
	}

}
