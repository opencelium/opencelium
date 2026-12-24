package io.opencelium.execution.node;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.springframework.web.util.UriUtils;

import io.opencelium.execution.request.NodeBodyFormat;
import io.opencelium.execution.request.PreparedRequest;
import io.opencelium.execution.request.RequestHeaders;
import io.opencelium.execution.request.RequestLimits;
import io.opencelium.execution.request.RequestNodeUrl;

/**
 * Makes the request of 1 {@code request} node whose values are all in the workflow, or finds each of its incorrect
 * fields. {@link FixedFields} first refuses a node with a part that needs a value of the run. The fields are then
 * examined in the order of the errors, until the errors are complete. The request is made only for a node without an
 * error.
 */
final class NodePreparation {

	/** A {@code request} node has no connector that gives a time limit. */
	private static final Duration TIME_LIMIT = Duration.ofSeconds(30);

	/** A server reads each of these parts of a path as another path, and not as the value of a parameter. */
	private static final Set<String> NO_PARTS_OF_A_PATH = Set.of("", ".", "..");

	private final NodeInput input;

	private final FixedFields fields;

	private final NodeErrors errors;

	private final RequestSize size;

	private NodePreparation(NodeInput input) {
		this.input = input;
		this.fields = new FixedFields(input);
		this.errors = new NodeErrors(input.alias(), input.path());
		this.size = new RequestSize(errors);
	}

	/**
	 * @return the node for each of its executions, or its errors
	 * @throws IllegalArgumentException as {@link NodeAction#prepare} describes it
	 */
	static NodePreparationResult of(NodeInput input) {
		return new NodePreparation(input).result();
	}

	/** The order of the calls is the order of the errors. */
	private NodePreparationResult result() {
		Optional<String> method = method();
		Optional<RequestNodeUrl> url = url();
		NodeHeaders nodeHeaders = new NodeHeaders(fields.header());
		Optional<NodeBodyFormat> format = format(nodeHeaders);
		Map<String, String> path = path();
		String query = TextPairs.ofQuery(fields.query(), errors, size);
		boolean unknownInTheHeader = format.filter(found -> isUnknown(found, NodeBodyFormat.Source.HEADER)).isPresent();
		Map<String, String> headers = nodeHeaders.texts(unknownInTheHeader, errors, size);
		Optional<String> body = errors.areComplete() ? Optional.empty()
				: format.flatMap(found -> NodeBodyText.of(found.kind(), fields.body(), errors, size));
		if (!errors.isEmpty()) {
			return new IncorrectNode(errors.list());
		}
		format.ifPresent(found -> headers.putIfAbsent(NodeHeaders.CONTENT_TYPE, found.mediaType()));
		PreparedRequest request = new PreparedRequest(method.orElseThrow(), url.orElseThrow().with(path, query), headers,
				body.orElse(null));
		return new PreparedRequestNode(input.alias(), input.path(), request,
				new RequestLimits(TIME_LIMIT, true, input.limits().maxResponseBytes()));
	}

	private Optional<String> method() {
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

	private Optional<RequestNodeUrl> url() {
		Optional<String> text = ValueText.of(fields.url(), NodeField.URL, errors);
		Optional<RequestNodeUrl> url = text.flatMap(RequestNodeUrl::of);
		if (text.isPresent() && url.isEmpty()) {
			errors.urlWithoutAddress();
		}
		if (url.filter(RequestNodeUrl::hasUserInformation).isPresent()) {
			errors.urlWithACredential();
		}
		return url;
	}

	/**
	 * The format of the body. The field {@code contentType} gets its error here, and the header {@code Content-Type} gets
	 * its error with the other headers.
	 *
	 * @return the format, also one that a node cannot send; empty for a node without a body, because its media type has no
	 *         effect
	 */
	private Optional<NodeBodyFormat> format(NodeHeaders headers) {
		Optional<String> contentType = fields.hasContentType()
				? ValueText.of(fields.contentType(), NodeField.CONTENT_TYPE, errors) : Optional.empty();
		if (!fields.hasBody()) {
			return Optional.empty();
		}
		NodeBodyFormat format = NodeBodyFormat.of(contentType.orElse(null), headers.mediaType());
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
		Map<String, Integer> copies = fields.url() instanceof String url ? RequestNodeUrl.pathCopies(url) : Map.of();
		Map<String, String> texts = new HashMap<>();
		for (Map.Entry<String, ?> parameter : fields.path().entrySet()) {
			if (errors.areComplete()) {
				break;
			}
			String name = parameter.getKey();
			NodeField field = NodeField.pathParameter(name);
			ValueText.of(parameter.getValue(), field, errors)
				.filter(text -> isPartOfAPath(field, text))
				.map(text -> UriUtils.encode(text, StandardCharsets.UTF_8))
				.filter(text -> size.add(field, (long) text.length() * copies.getOrDefault(name, 0)))
				.ifPresent(text -> texts.put(name, text));
		}
		return texts;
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
