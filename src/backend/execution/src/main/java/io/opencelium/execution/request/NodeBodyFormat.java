package io.opencelium.execution.request;

import java.util.Optional;

import io.opencelium.common.invoker.BodyKind;

public record NodeBodyFormat(String mediaType, BodyKind kind, Source source) {

	public enum Source {

		FIELD,

		HEADER,

		DEFAULT

	}

	private static final NodeBodyFormat DEFAULT = new NodeBodyFormat("application/json", BodyKind.JSON, Source.DEFAULT);

	public static NodeBodyFormat of(String contentType, String header) {
		return of(contentType, Source.FIELD).or(() -> of(header, Source.HEADER)).orElse(DEFAULT);
	}

	private static Optional<NodeBodyFormat> of(String mediaType, Source source) {
		return Optional.ofNullable(mediaType)
			.flatMap(BodyKind::of)
			.map(kind -> new NodeBodyFormat(mediaType, kind, source));
	}

	/** Without the media type, which is a text of the node: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "NodeBodyFormat[kind=" + kind + ", source=" + source + "]";
	}

}
