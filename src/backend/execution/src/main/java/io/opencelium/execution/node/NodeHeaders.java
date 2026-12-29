package io.opencelium.execution.node;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.BiFunction;

import io.opencelium.execution.request.RequestHeaders;

final class NodeHeaders {

	static final String CONTENT_TYPE = "Content-Type";

	private final Map<String, Object> values = new LinkedHashMap<>();

	NodeHeaders(Map<String, ?> header) {
		header.forEach((name, value) -> {
			if (value != null && !RequestHeaders.isWrittenByTheHttpClient(name)) {
				values.put(name, value);
			}
		});
	}

	NodeHeaders with(String name, Object value) {
		Map<String, Object> changed = new LinkedHashMap<>(values);
		changed.put(nameLike(name).orElse(name), value);
		return new NodeHeaders(changed);
	}

	NodeHeaders withEach(BiFunction<String, Object, Object> values) {
		Map<String, Object> changed = new LinkedHashMap<>();
		this.values.forEach((name, value) -> changed.put(name, values.apply(name, value)));
		return new NodeHeaders(changed);
	}

	NodeHeaders withTheMediaTypeOfTheRun(NodeTexts texts) {
		if (!(value(CONTENT_TYPE) instanceof OpenValue open)) {
			return this;
		}
		Object given = texts.withoutErrors().given(open, NodeField.header(CONTENT_TYPE));
		if (given == open) {
			return this;
		}
		NodeHeaders changed = with(CONTENT_TYPE, given);
		// A header with the value null does not go out, so another one with this name in another case can give the
		// media type.
		return given == null ? changed.withTheMediaTypeOfTheRun(texts) : changed;
	}

	Object value(String name) {
		return nameLike(name).map(values::get).orElse(null);
	}

	Optional<String> nameLike(String name) {
		return values.keySet().stream().filter(name::equalsIgnoreCase).findFirst();
	}

	boolean haveAMediaType() {
		return mediaTypeName().isPresent();
	}

	boolean haveAnOpenMediaType(NodeTexts texts) {
		return mediaTypeName().map(values::get).filter(texts::areOpen).isPresent();
	}

	String mediaType(NodeTexts texts) {
		return switch (value(CONTENT_TYPE)) {
			case String _, RunText _, RunValue(String _) ->
				texts.withoutErrors().of(value(CONTENT_TYPE), NodeField.header(CONTENT_TYPE)).orElse(null);
			case null, default -> null;
		};
	}

	Map<String, Object> withPlaceholders(NodeTexts texts) {
		Map<String, Object> headers = new LinkedHashMap<>();
		values.forEach((name, value) -> texts.withPlaceholders(value, NodeField.header(name))
			.ifPresent(text -> headers.put(name, text)));
		return headers;
	}

	Collection<Object> values() {
		return values.values();
	}

	private Optional<String> mediaTypeName() {
		return nameLike(CONTENT_TYPE);
	}

	Map<String, String> texts(boolean unknownFormat, NodeTexts texts, NodeErrors errors, RequestSize size) {
		Optional<String> incorrectMediaType = unknownFormat ? mediaTypeName() : Optional.empty();
		// Not case-sensitive, because the caller adds the header Content-Type only when no header has this name in any
		// case.
		Map<String, String> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		Set<String> names = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
		for (Map.Entry<String, Object> header : values.entrySet()) {
			if (errors.areComplete()) {
				break;
			}
			String name = header.getKey();
			NodeField field = NodeField.header(name);
			Object value = texts.given(header.getValue(), field);
			// Only a later fill or the send knows if an open header goes out, so its name must not count as a repeated
			// one yet.
			if (value == null || value instanceof OpenValue open && open.canBeNull()) {
				continue;
			}
			boolean repeated = !names.add(name);
			if (incorrectMediaType.filter(name::equals).isPresent()) {
				errors.unknownFormat(field);
				continue;
			}
			size.add(field, texts.charactersOfTheRunIn(value));
			texts.of(value, field)
				.filter(text -> isCorrect(field, name, text, repeated, errors))
				.filter(text -> size.add(field, (long) name.length() + text.length()))
				.ifPresent(text -> headers.put(name, text));
		}
		return headers;
	}

	private static boolean isCorrect(NodeField field, String name, String text, boolean repeated, NodeErrors errors) {
		if (!RequestHeaders.isToken(name)) {
			errors.incorrectHeaderName(field);
		}
		else if (!RequestHeaders.isValue(text)) {
			errors.incorrectCharacter(field);
		}
		else if (repeated) {
			errors.repeatedHeader(field);
		}
		else {
			return true;
		}
		return false;
	}

}
