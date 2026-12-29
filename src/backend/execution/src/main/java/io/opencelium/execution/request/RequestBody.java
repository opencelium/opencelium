package io.opencelium.execution.request;

import java.util.Optional;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.BodyKind;

/**
 * The body of a request of each body kind of the invoker format: JSON, also GraphQL, XML, form, multipart, and text or
 * binary. The media type of the body gives its kind, and 1 {@link BodyWriter} for each kind writes the text. The text
 * can hold a credential, so the text of the record shows only the content type.
 */
record RequestBody(String contentType, String text) {

	private static final BodyWriter JSON = new JsonBodyWriter();

	private static final BodyWriter XML = new XmlBodyWriter();

	private static final BodyWriter FORM = new FormBodyWriter();

	private static final BodyWriter MULTIPART = new MultipartBodyWriter();

	private static final BodyWriter TEXT = new TextBodyWriter();

	/** @return the body of the request; empty for a body without a media type and for a body with an incorrect one */
	static Optional<RequestBody> of(Body body, UnaryOperator<String> fill, RequestBytes size) {
		if (body.contentType() == null) {
			return Optional.empty();
		}
		return BodyKind.of(body.contentType()).map(kind -> writerOf(kind).write(body, fill, new RequestText(size)));
	}

	private static BodyWriter writerOf(BodyKind kind) {
		return switch (kind) {
			case JSON -> JSON;
			case XML -> XML;
			case FORM -> FORM;
			case MULTIPART -> MULTIPART;
			case TEXT -> TEXT;
		};
	}

	/** Only the content type: the text can hold a credential, and a log line shows a record. */
	@Override
	public String toString() {
		return "RequestBody[contentType=" + contentType + "]";
	}

}
