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
 * Examines the fields of 1 node and makes its request. The caller examines the URL with {@link NodeUrl}, and then the
 * start value of a list, between the 2 operations of this class, because the order of the calls is the order of the
 * errors. The work stops when the errors are complete.
 */
final class NodeRequestWriter {

	/** A server reads each of these parts of a path as another path, and not as the value of a parameter. */
	private static final Set<String> NO_PARTS_OF_A_PATH = Set.of("", ".", "..");

	private final FixedFields fields;

	private final NodeTexts texts;

	private final NodeErrors errors;

	private final RequestSize size;

	/**
	 * @param fields the fields of the node
	 * @param texts  gives the text of each field; a field that it says is open is not examined
	 * @param errors gets the error of each incorrect field
	 */
	NodeRequestWriter(FixedFields fields, NodeTexts texts, NodeErrors errors) {
		this.fields = fields;
		this.texts = texts;
		this.errors = errors;
		this.size = new RequestSize(errors);
	}

	/** @return the method of the node; empty for an incorrect one */
	static Optional<String> method(FixedFields fields, NodeErrors errors) {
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
		NodeHeaders nodeHeaders = fields.headers();
		Optional<NodeBodyFormat> format = format(nodeHeaders);
		Map<String, String> path = path();
		String query = TextPairs.ofQuery(fields.query(), texts, errors, size);
		boolean unknownInTheHeader = format.filter(found -> isUnknown(found, NodeBodyFormat.Source.HEADER)).isPresent();
		Map<String, String> headers = nodeHeaders.texts(unknownInTheHeader, texts, errors, size);
		Optional<String> body = errors.areComplete() ? Optional.empty()
				: format.flatMap(found -> NodeBodyText.of(found.kind(), fields.body(), texts, errors, size));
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
				ValueText.of(fields.contentType(), NodeField.CONTENT_TYPE, errors);
			}
			return Optional.empty();
		}
		if (texts.areOpen(fields.contentType())) {
			return Optional.empty();
		}
		Optional<String> contentType = fields.hasContentType()
				? texts.of(fields.contentType(), NodeField.CONTENT_TYPE) : Optional.empty();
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
		return Optional.of(format);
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
			Object value = parameter.getValue();
			// A name that only the fragment of the URL has does not go out, so an item for it can be without a value.
			if (texts.areOpen(value) || !copies.containsKey(name) && texts.haveAPlaceholder(value)) {
				continue;
			}
			NodeField field = NodeField.pathParameter(name);
			texts.of(value, field)
				.filter(text -> isPartOfAPath(field, text))
				.map(text -> UriUtils.encode(text, StandardCharsets.UTF_8))
				.filter(text -> size.add(field, (long) text.length() * copies.getOrDefault(name, 0)))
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
