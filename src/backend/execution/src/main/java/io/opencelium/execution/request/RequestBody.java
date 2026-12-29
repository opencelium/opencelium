package io.opencelium.execution.request;

import java.util.Optional;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.BodyKind;

record RequestBody(String contentType, String text) {

	private static final BodyWriter JSON = new JsonBodyWriter();

	private static final BodyWriter XML = new XmlBodyWriter();

	private static final BodyWriter FORM = new FormBodyWriter();

	private static final BodyWriter MULTIPART = new MultipartBodyWriter();

	private static final BodyWriter TEXT = new TextBodyWriter();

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

	/** Without the text, which can hold a credential: a log line can show the text of a record. */
	@Override
	public String toString() {
		return "RequestBody[contentType=" + contentType + "]";
	}

}
