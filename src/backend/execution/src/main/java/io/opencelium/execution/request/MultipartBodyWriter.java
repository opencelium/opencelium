package io.opencelium.execution.request;

import java.util.UUID;
import java.util.function.Function;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.ValueFormat;

/**
 * Writes the body of the media type {@code multipart/form-data}: each top-level scalar field with a default value is 1
 * part, in the order of the file. A field with the format {@code binary} is a file part, with the field name as the
 * file name and the content type {@code application/octet-stream}; each other field is a text part. An object field
 * and an array field are no part of the body. The content type of the request is the type and the subtype of the media
 * type of the body with 1 parameter {@code boundary}, which is random, so that no value of the body can hold it. The
 * other parameters of the media type of the body are not part of it, so that the content type has 1 boundary only.
 */
final class MultipartBodyWriter implements BodyWriter {

	private static final String LINE_BREAK = "\r\n";

	private static final String BINARY = ValueFormat.BINARY.formatName();

	@Override
	public RequestBody write(Body body, Function<String, String> itemValue) {
		String boundary = "----OpenCeliumBoundary" + UUID.randomUUID().toString().replace("-", "");
		StringBuilder parts = new StringBuilder();
		for (Field field : FieldShape.namedScalars(body.fields())) {
			DefaultValue.text(field.value(), itemValue).ifPresent(text -> appendPart(field, text, boundary, parts));
		}
		parts.append("--").append(boundary).append("--").append(LINE_BREAK);
		return new RequestBody(mediaTypeWithoutParameters(body.contentType()) + "; boundary=" + boundary,
				parts.toString());
	}

	private static void appendPart(Field field, String text, String boundary, StringBuilder parts) {
		String name = quoted(field.name());
		parts.append("--").append(boundary).append(LINE_BREAK);
		parts.append("Content-Disposition: form-data; name=\"").append(name).append('"');
		if (BINARY.equals(field.format())) {
			parts.append("; filename=\"").append(name).append('"').append(LINE_BREAK);
			parts.append("Content-Type: application/octet-stream");
		}
		parts.append(LINE_BREAK).append(LINE_BREAK).append(text).append(LINE_BREAK);
	}

	/** @return the type and the subtype of the media type, without a parameter and without white space around them */
	private static String mediaTypeWithoutParameters(String mediaType) {
		int parameters = mediaType.indexOf(';');
		return (parameters < 0 ? mediaType : mediaType.substring(0, parameters)).trim();
	}

	/** The name for a quoted parameter of a header: a quote and a line break would end the parameter. */
	private static String quoted(String name) {
		return name.replace("\"", "%22").replace("\r", "%0D").replace("\n", "%0A");
	}

}
