package io.opencelium.execution.request;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.function.UnaryOperator;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;

final class FormBodyWriter implements BodyWriter {

	@Override
	public RequestBody write(Body body, UnaryOperator<String> fill, RequestText text) {
		String separator = "";
		for (Field field : FieldShape.namedScalars(body.fields())) {
			Optional<String> value = DefaultValue.text(field.value(), fill);
			if (value.isPresent()) {
				text.append(separator);
				appendEncoded(field.name(), text);
				text.append('=');
				appendEncoded(value.get(), text);
				separator = "&";
			}
		}
		return new RequestBody(body.contentType(), text.text());
	}

	private static void appendEncoded(String part, RequestText text) {
		text.append(URLEncoder.encode(part, StandardCharsets.UTF_8));
	}

}
