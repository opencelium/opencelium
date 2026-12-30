package io.opencelium.core.trigger.webhook;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.jspecify.annotations.Nullable;

import io.opencelium.core.tenant.json.StoredJson;
import io.opencelium.core.trigger.shared.FieldError;
import io.opencelium.core.trigger.shared.FieldProblem;
import io.opencelium.core.trigger.shared.FieldRules;
import io.opencelium.execution.request.RequestHeaders;

/// `signature` is null when the body does not have it, and when `errors` is not empty.
record SignatureFields(@Nullable SignatureForm signature, List<FieldError> errors) {

	static final String SIGNATURE = "signature";

	static final int PREFIX_MAX_LENGTH = 50;

	private static final String HEADER = "header";

	private static final String PREFIX = "prefix";

	private static final String ENCODING = "encoding";

	private static final Set<String> FIELDS = Set.of(HEADER, PREFIX, ENCODING);

	SignatureFields {
		errors = List.copyOf(errors);
	}

	static SignatureFields examine(@Nullable Object signature) {
		if (signature == null) {
			return new SignatureFields(null, List.of());
		}
		if (!(signature instanceof Map<?, ?> object)) {
			return new SignatureFields(null, List.of(new FieldError(SIGNATURE, FieldProblem.WRONG_TYPE)));
		}
		Map<String, @Nullable Object> fields = new LinkedHashMap<>();
		object.forEach((field, value) -> fields.put((String) field, value));
		List<FieldError> errors = new ArrayList<>();
		String header = FieldRules.textAs(text -> Optional.of(text).filter(SignatureFields::isPermittedHeader), HEADER,
				fields, errors);
		String prefix = fields.get(PREFIX) == null ? null : FieldRules
			.textAs(text -> Optional.of(text).filter(SignatureFields::isPermittedPrefix), PREFIX, fields, errors);
		SignatureEncoding encoding = FieldRules.textAs(SignatureEncoding::of, ENCODING, fields, errors);
		FieldRules.refuseOthers(FIELDS, fields, errors);
		return errors.isEmpty() ? new SignatureFields(new SignatureForm(header, prefix, encoding), List.of())
				: new SignatureFields(null,
						errors.stream()
							.map(error -> new FieldError(SIGNATURE + "." + error.field(), error.problem()))
							.toList());
	}

	/// Core reads the value of the refused header as an access key.
	private static boolean isPermittedHeader(String name) {
		return RequestHeaders.isToken(name) && !name.equalsIgnoreCase(AccessKeyPlace.HEADER_NAME);
	}

	private static boolean isPermittedPrefix(String prefix) {
		return prefix.codePointCount(0, prefix.length()) <= PREFIX_MAX_LENGTH && StoredJson.keepsText(prefix);
	}

}
