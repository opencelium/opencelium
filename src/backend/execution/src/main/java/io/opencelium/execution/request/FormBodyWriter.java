package io.opencelium.execution.request;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.function.Function;

import io.opencelium.common.invoker.Body;
import io.opencelium.common.invoker.Field;

/**
 * Writes the body of the media type {@code application/x-www-form-urlencoded}: each top-level scalar field with a
 * default value is 1 pair, in the order of the file. The name and the value of a pair are URL-encoded in UTF-8, and the
 * pairs have {@code &} between them. An object field and an array field are no part of the body.
 */
final class FormBodyWriter implements BodyWriter {

	@Override
	public RequestBody write(Body body, Function<String, String> itemValue, BodyText text) {
		String separator = "";
		for (Field field : FieldShape.namedScalars(body.fields())) {
			Optional<String> value = DefaultValue.text(field.value(), itemValue);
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

	private static void appendEncoded(String part, BodyText text) {
		text.append(URLEncoder.encode(text.examine(part), StandardCharsets.UTF_8));
	}

}
