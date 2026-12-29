package io.opencelium.execution.request;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.PlaceholderText;

/** For 1 request only: the object holds the protected values and the values that it made from them. */
public final class ItemValues {

	/** A long sequence of computed items, in which each one names the next one, would overflow the stack. */
	public static final int MAX_SEQUENCE_LENGTH = 100;

	private static final String PUBLIC = "public";

	private static final String PRIVATE = "private";

	private static final String BASE64 = "base64";

	private final SharedConnector connector;

	private final Map<String, String> protectedValues;

	private final Map<String, String> stepValues;

	private final long maxCharacters;

	private final Map<String, MadeValue> made = new HashMap<>();

	private long characters;

	private int depth;

	private int sequenceBelow;

	public ItemValues(SharedConnector connector, Map<String, String> protectedValues, Map<String, String> stepValues) {
		this(connector, protectedValues, stepValues, RequestLimits.MAX_CHARACTERS);
	}

	ItemValues(SharedConnector connector, Map<String, String> protectedValues, Map<String, String> stepValues,
			long maxCharacters) {
		this.connector = connector;
		this.protectedValues = protectedValues;
		this.stepValues = stepValues;
		this.maxCharacters = maxCharacters;
	}

	public String valueOf(String name) {
		return counted(textOf(name));
	}

	/**
	 * Must come before the text goes anywhere: in a small invoker, items that each name the next one 2 times can give a
	 * value of gigabytes.
	 */
	String counted(String text) {
		characters += text.length();
		if (characters > maxCharacters) {
			throw new ItemLimitException(ItemLimitException.Limit.CHARACTERS);
		}
		return text;
	}

	private String textOf(String name) {
		ConfigItem item = connector.item(name);
		if (item != null && PRIVATE.equals(item.access())) {
			return privateValue(item);
		}
		String text = item != null && PUBLIC.equals(item.access()) ? connector.publicValues().get(name)
				: protectedValues.get(name);
		return text == null ? "" : text;
	}

	private String privateValue(ConfigItem item) {
		MadeValue known = made.get(item.name());
		if (known == null) {
			known = make(item);
			made.put(item.name(), known);
		}
		// Also for a value that is made already, so that the limit does not depend on the order of the placeholders.
		if (depth + known.sequence() > MAX_SEQUENCE_LENGTH) {
			throw new ItemLimitException(ItemLimitException.Limit.SEQUENCE);
		}
		sequenceBelow = Math.max(sequenceBelow, known.sequence());
		return known.value();
	}

	private MadeValue make(ConfigItem item) {
		String text = item.value();
		if (text == null) {
			return new MadeValue("", 0);
		}
		if (PlaceholderText.examine(text, Set.of()) == PlaceholderText.Outcome.STEP_REFERENCE) {
			// The value is from an external system, so it is only data: a placeholder in it must not get the value of
			// another item.
			return new MadeValue(stepValues.getOrDefault(item.name(), ""), 0);
		}
		if (depth == MAX_SEQUENCE_LENGTH) {
			throw new ItemLimitException(ItemLimitException.Limit.SEQUENCE);
		}
		int sequenceOfTheCaller = sequenceBelow;
		sequenceBelow = 0;
		depth++;
		try {
			String replaced = PlaceholderText.replacePlaceholders(text, this::valueOf);
			// The value counts only after this method, so a text above the limit is refused here, before the encoding
			// makes a second copy of it.
			if (characters + replaced.length() > maxCharacters) {
				throw new ItemLimitException(ItemLimitException.Limit.CHARACTERS);
			}
			return new MadeValue(encoded(replaced, item.encode()), sequenceBelow + 1);
		}
		finally {
			depth--;
			sequenceBelow = sequenceOfTheCaller;
		}
	}

	private static String encoded(String text, String encode) {
		if (encode == null) {
			return text;
		}
		if (!BASE64.equals(encode)) {
			throw new IllegalArgumentException("An item has an encoding that the invoker format does not have.");
		}
		return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
	}

	private record MadeValue(String value, int sequence) {

		/** Without the value, which can hold a credential: a log line can show the text of a record. */
		@Override
		public String toString() {
			return "MadeValue[sequence=" + sequence + "]";
		}

	}

}
