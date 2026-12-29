package io.opencelium.execution.request;

import java.util.UUID;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;
import io.opencelium.common.invoker.ValueFormat;

final class MultipartBodyWriter implements BodyWriter {

	private static final String LINE_BREAK = "\r\n";

	private static final String BINARY = ValueFormat.BINARY.formatName();

	@Override
	public RequestBody write(Body body, UnaryOperator<String> fill, RequestText text) {
		// Random, so that no value of the body can hold it and start a part of its own.
		String boundary = "----OpenCeliumBoundary" + UUID.randomUUID().toString().replace("-", "");
		for (Field field : FieldShape.namedScalars(body.fields())) {
			DefaultValue.text(field.value(), fill).ifPresent(value -> appendPart(field, value, boundary, text));
		}
		text.append("--").append(boundary).append("--").append(LINE_BREAK);
		// Without the parameters of the invoker: one of them can be a second boundary.
		return new RequestBody(mediaTypeWithoutParameters(body.contentType()) + "; boundary=" + boundary,
				text.text());
	}

	private static void appendPart(Field field, String value, String boundary, RequestText parts) {
		String name = quoted(field.name());
		parts.append("--").append(boundary).append(LINE_BREAK);
		parts.append("Content-Disposition: form-data; name=\"").append(name).append('"');
		if (BINARY.equals(field.format())) {
			parts.append("; filename=\"").append(name).append('"').append(LINE_BREAK);
			parts.append("Content-Type: application/octet-stream");
		}
		parts.append(LINE_BREAK).append(LINE_BREAK).append(value).append(LINE_BREAK);
	}

	private static String mediaTypeWithoutParameters(String mediaType) {
		int parameters = mediaType.indexOf(';');
		return (parameters < 0 ? mediaType : mediaType.substring(0, parameters)).trim();
	}

	/** A quote or a line break would end the parameter of the header. */
	private static String quoted(String name) {
		return name.replace("\"", "%22").replace("\r", "%0D").replace("\n", "%0A");
	}

}
