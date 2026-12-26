package io.opencelium.execution.request;

import java.util.Optional;
import java.util.function.Function;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.BodyKind;

/**
 * The body of a request of each body kind of the invoker format: JSON, also GraphQL, XML, form, multipart, and text or
 * binary. The media type of the body gives its kind, and 1 {@link BodyWriter} for each kind writes the text. The text
 * can hold a credential, so the text of the record shows only the content type.
 *
 * @param contentType the value of the header {@code Content-Type} of the request; a multipart body adds its boundary
 * @param text        the body
 */
record RequestBody(String contentType, String text) {

	private static final BodyWriter JSON = new JsonBodyWriter();

	private static final BodyWriter XML = new XmlBodyWriter();

	private static final BodyWriter FORM = new FormBodyWriter();

	private static final BodyWriter MULTIPART = new MultipartBodyWriter();

	private static final BodyWriter TEXT = new TextBodyWriter();

	/**
	 * @param body      the shape of the body of a request
	 * @param itemValue gives the text for the item name of a placeholder; it must not give {@code null}
	 * @param size      counts the bytes of the request, also of the parts before the body
	 * @return the body of the request; empty for a body without a media type and for a body with an incorrect one
	 * @throws RequestSizeException     when the request is too large with the body
	 * @throws IllegalArgumentException when a default value has an incorrect placeholder; the message holds no part of
	 *                                  the text
	 */
	static Optional<RequestBody> of(Body body, Function<String, String> itemValue, RequestBytes size) {
		if (body.contentType() == null) {
			return Optional.empty();
		}
		return BodyKind.of(body.contentType()).map(kind -> writerOf(kind).write(body, itemValue, new BodyText(size)));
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
