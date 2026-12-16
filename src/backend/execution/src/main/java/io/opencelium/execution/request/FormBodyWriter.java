package io.opencelium.execution.request;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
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
	public RequestBody write(Body body, Function<String, String> itemValue) {
		List<String> pairs = new ArrayList<>();
		for (Field field : FieldShape.namedScalars(body.fields())) {
			DefaultValue.text(field.value(), itemValue)
				.ifPresent(text -> pairs.add(encoded(field.name()) + "=" + encoded(text)));
		}
		return new RequestBody(body.contentType(), String.join("&", pairs));
	}

	private static String encoded(String text) {
		return URLEncoder.encode(text, StandardCharsets.UTF_8);
	}

}
