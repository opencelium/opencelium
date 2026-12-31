package io.opencelium.core.workflow.rules;

import java.math.BigInteger;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

import io.opencelium.core.tenant.json.StoredJson;

final class ValueRules {

	private ValueRules() {
	}

	static void anyText(JsonPart value, Findings errors) {
		text(value, errors);
	}

	static BiConsumer<JsonPart, Findings> nameWithin(int minLength, int maxLength) {
		return (value, errors) -> text(value, errors).ifPresent(text -> {
			if (length(text) < minLength || length(text) > maxLength) {
				errors.add(value, CheckCode.OUTSIDE_LIMITS);
			}
			else if (text.codePoints().anyMatch(Character::isISOControl)) {
				errors.add(value, CheckCode.CONTROL_CHARACTER);
			}
		});
	}

	static BiConsumer<JsonPart, Findings> textOfAtMost(int maxLength) {
		return (value, errors) -> text(value, errors).filter(text -> length(text) > maxLength)
			.ifPresent(_ -> errors.add(value, CheckCode.OUTSIDE_LIMITS));
	}

	static BiConsumer<JsonPart, Findings> textWith(Predicate<String> form) {
		return (value, errors) -> text(value, errors).filter(form.negate())
			.ifPresent(_ -> errors.add(value, CheckCode.INVALID_VALUE));
	}

	static BiConsumer<JsonPart, Findings> wholeNumber(long smallest, long largest) {
		return wholeNumberWith(number -> number.compareTo(BigInteger.valueOf(smallest)) >= 0
				&& number.compareTo(BigInteger.valueOf(largest)) <= 0);
	}

	static BiConsumer<JsonPart, Findings> wholeNumberFrom(long smallest) {
		return wholeNumberWith(number -> number.compareTo(BigInteger.valueOf(smallest)) >= 0);
	}

	private static BiConsumer<JsonPart, Findings> wholeNumberWith(Predicate<BigInteger> limits) {
		return (value, errors) -> {
			Optional<BigInteger> number = wholeNumberOf(value);
			if (number.isEmpty()) {
				errors.add(value, CheckCode.WRONG_TYPE);
			}
			else if (!limits.test(number.get())) {
				errors.add(value, CheckCode.OUTSIDE_LIMITS);
			}
		};
	}

	static Optional<BigInteger> wholeNumberOf(JsonPart value) {
		return switch (value.value()) {
			case Integer number -> Optional.of(BigInteger.valueOf(number));
			case Long number -> Optional.of(BigInteger.valueOf(number));
			case BigInteger number -> Optional.of(number);
			case null, default -> Optional.empty();
		};
	}

	static void truthValue(JsonPart value, Findings errors) {
		if (!(value.value() instanceof Boolean)) {
			errors.add(value, CheckCode.WRONG_TYPE);
		}
	}

	static BiConsumer<JsonPart, Findings> object(BiConsumer<JsonPart, Findings> rule) {
		return (value, errors) -> {
			if (value.isObject()) {
				rule.accept(value, errors);
			}
			else {
				errors.add(value, CheckCode.WRONG_TYPE);
			}
		};
	}

	static void anyList(JsonPart value, Findings errors) {
		if (!value.isList()) {
			errors.add(value, CheckCode.WRONG_TYPE);
		}
	}

	static BiConsumer<JsonPart, Findings> list(BiConsumer<JsonPart, Findings> rule) {
		return (value, errors) -> {
			if (value.isList()) {
				rule.accept(value, errors);
			}
			else {
				errors.add(value, CheckCode.WRONG_TYPE);
			}
		};
	}

	static Optional<String> text(JsonPart value, Findings errors) {
		Optional<String> text = textType(value, errors);
		if (text.isPresent() && !StoredJson.keepsText(text.get())) {
			errors.add(value, CheckCode.INVALID_VALUE);
			return Optional.empty();
		}
		return text;
	}

	static Optional<String> textType(JsonPart value, Findings errors) {
		if (value.value() instanceof String text) {
			return Optional.of(text);
		}
		errors.add(value, CheckCode.WRONG_TYPE);
		return Optional.empty();
	}

	static int length(String text) {
		return text.codePointCount(0, text.length());
	}

}
