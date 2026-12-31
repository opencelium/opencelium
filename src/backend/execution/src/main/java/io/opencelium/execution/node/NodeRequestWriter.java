package io.opencelium.execution.node;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.web.util.UriUtils;

import io.opencelium.common.invoker.BodyKind;
import io.opencelium.execution.request.NodeBodyFormat;
import io.opencelium.execution.request.NodeUrlText;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestHeaders;
import io.opencelium.execution.request.RequestNodeUrl;

final class NodeRequestWriter {

	/** A server reads each of these parts as another path, and not as the value of a parameter. */
	private static final Set<String> NO_PARTS_OF_A_PATH = Set.of("", ".", "..");

	private final NodeFields fields;

	private final NodeTexts texts;

	private final NodeErrors errors;

	private final RequestSize size;

	NodeRequestWriter(NodeFields fields, NodeTexts texts, NodeErrors errors) {
		this.fields = fields;
		this.texts = texts;
		this.errors = errors;
		this.size = new RequestSize(errors);
	}

	static Optional<PreparedRequest> ofRequestNode(NodeFields fields, NodeTexts texts, NodeErrors errors) {
		Optional<String> method = method(fields, errors);
		NodeFields filled = NodeUrl.filled(fields, texts);
		Optional<RequestNodeUrl> url = NodeUrl.ofRequestNode(filled, errors);
		return new NodeRequestWriter(filled, texts, errors).request(method,
				texts.areOpenIn(fields) ? Optional.empty() : url);
	}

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

	Optional<PreparedRequest> request(Optional<String> method, Optional<RequestNodeUrl> url) {
		NodeHeaders nodeHeaders = fields.headers().withTheMediaTypeOfTheRun(texts);
		Optional<NodeBodyFormat> format = format(nodeHeaders);
		// Only JSON has a list that a part of the list can replace.
		boolean cannotBeDivided = fields.isDivided()
				&& format.filter(found -> found.kind() != BodyKind.JSON).isPresent();
		if (cannotBeDivided) {
			errors.splitBodyFormat();
		}
		Map<String, String> path = path();
		String query = TextPairs.ofQuery(fields.query(), texts, errors, size);
		boolean unknownInTheHeader = format.filter(found -> isUnknown(found, NodeBodyFormat.Source.HEADER)).isPresent();
		Map<String, String> headers = nodeHeaders.texts(unknownInTheHeader, texts, errors, size);
		Optional<String> body = errors.areComplete() || cannotBeDivided ? Optional.empty() : body(format);
		if (!errors.isEmpty() || method.isEmpty() || url.isEmpty()) {
			return Optional.empty();
		}
		format.ifPresent(found -> headers.putIfAbsent(NodeHeaders.CONTENT_TYPE, found.mediaType()));
		return Optional.of(new PreparedRequest(method.get(), url.get().with(path, query), headers, body.orElse(null)));
	}

	private Optional<NodeBodyFormat> format(NodeHeaders headers) {
		if (!fields.hasBody()) {
			if (fields.hasContentType()) {
				// Only for the errors of the value: without a body, the media type does not go out.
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
			size.add(NodeField.CONTENT_TYPE, (long) NodeHeaders.CONTENT_TYPE.length() + format.mediaType().length());
		}
		return Optional.of(format);
	}

	private Optional<String> body(Optional<NodeBodyFormat> format) {
		return format.isPresent() ? NodeBodyText.of(format.get().kind(), fields, texts, errors, size)
				: NodeBodyText.ofAnUnknownFormat(fields.body(), texts);
	}

	private static boolean isUnknown(NodeBodyFormat format, NodeBodyFormat.Source source) {
		return format.source() == source && !NodeBodyText.isPossible(format.kind());
	}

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
				// Only the fragment of the URL has the name, so the value does not go out. An item in it possibly has
				// no value, because the node needs no authentication step for it.
				value = texts.withPlaceholders(given, field);
			}
			value.filter(text -> isPartOfAPath(field, text))
				.map(text -> UriUtils.encode(text, StandardCharsets.UTF_8))
				.filter(text -> size.add(field, (long) text.length() * copies.getOrDefault(name, 1)))
				.ifPresent(text -> encoded.put(name, text));
		}
		return encoded;
	}

	private boolean isPartOfAPath(NodeField field, String text) {
		if (NO_PARTS_OF_A_PATH.contains(text)) {
			errors.noPartOfAPath(field);
			return false;
		}
		return true;
	}

}
