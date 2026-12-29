package io.opencelium.execution.node;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import org.springframework.web.util.UriUtils;

final class TextPairs {

	private final UnaryOperator<String> encoding;

	private final NodeTexts texts;

	private final NodeErrors errors;

	private final RequestSize size;

	private final StringBuilder pairs = new StringBuilder();

	private TextPairs(UnaryOperator<String> encoding, NodeTexts texts, NodeErrors errors, RequestSize size) {
		this.encoding = encoding;
		this.texts = texts;
		this.errors = errors;
		this.size = size;
	}

	static String ofQuery(Map<String, ?> parameters, NodeTexts texts, NodeErrors errors, RequestSize size) {
		return new TextPairs(text -> UriUtils.encode(text, StandardCharsets.UTF_8), texts, errors, size)
			.of(parameters, NodeField::queryParameter);
	}

	static String ofForm(Map<String, ?> fields, Function<String, NodeField> fieldOf, NodeTexts texts,
			NodeErrors errors, RequestSize size) {
		return new TextPairs(text -> URLEncoder.encode(text, StandardCharsets.UTF_8), texts, errors, size)
			.of(fields, fieldOf);
	}

	private String of(Map<String, ?> values, Function<String, NodeField> fieldOf) {
		for (Map.Entry<String, ?> value : values.entrySet()) {
			if (errors.areComplete()) {
				break;
			}
			addField(fieldOf.apply(value.getKey()), encoding.apply(value.getKey()), value.getValue());
		}
		return pairs.toString();
	}

	private void addField(NodeField field, String name, Object value) {
		Object given = RunValue.opened(texts.given(value, field));
		List<?> elements = given instanceof List<?> list ? list : Collections.singletonList(given);
		for (Object element : elements) {
			if (!addPair(field, name, texts.given(element, field))) {
				return;
			}
		}
	}

	private boolean addPair(NodeField field, String name, Object element) {
		if (element == null) {
			return true;
		}
		if (RunValue.isObjectOrList(element)) {
			errors.noValues(field);
			return false;
		}
		if (texts.areOpen(element)) {
			return !texts.haveNoValueFor(element) && size.add(field, texts.charactersOfTheRunIn(element));
		}
		Optional<String> text = texts.of(element, field).map(encoding);
		// Counted before it is kept: 1E999 gives 1,000 digits, so a list of 10 MB can give a text of more than 1 GB.
		if (text.isEmpty() || !size.add(field, (long) name.length() + text.get().length())) {
			return false;
		}
		if (!pairs.isEmpty()) {
			pairs.append('&');
		}
		pairs.append(name).append('=').append(text.get());
		return true;
	}

}
