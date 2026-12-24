package io.opencelium.execution.request;

import java.util.Optional;

import io.opencelium.common.invoker.BodyKind;

/**
 * The format of the body of a node. The first of these 3 texts that is a media type gives it: the field
 * {@code contentType} of the node, its header {@code Content-Type}, and {@code application/json}.
 *
 * @param mediaType the media type that counts, as the node has it. A request sends it when the node has no header
 *                  {@code Content-Type}, because that header goes out as it is in the node.
 * @param kind      the kind of the body that the media type gives
 */
public record NodeBodyFormat(String mediaType, BodyKind kind) {

	private static final NodeBodyFormat DEFAULT = new NodeBodyFormat("application/json", BodyKind.JSON);

	/**
	 * @param contentType the field {@code contentType} of the node; {@code null} for a node without it
	 * @param header      the value of the header {@code Content-Type} of the node; {@code null} for a node without it
	 */
	public static NodeBodyFormat of(String contentType, String header) {
		return of(contentType).or(() -> of(header)).orElse(DEFAULT);
	}

	private static Optional<NodeBodyFormat> of(String mediaType) {
		return Optional.ofNullable(mediaType)
			.flatMap(BodyKind::of)
			.map(kind -> new NodeBodyFormat(mediaType, kind));
	}

	/** Only the kind: a parameter of the media type is a text of the node. */
	@Override
	public String toString() {
		return "NodeBodyFormat[kind=" + kind + "]";
	}

}
