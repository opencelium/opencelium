package io.opencelium.execution.request;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import io.opencelium.common.invoker.ConfigItem;
import io.opencelium.common.invoker.PlaceholderText;

/**
 * The value of the item that a placeholder of a request names, for 1 request. A public item takes its text from the
 * public values, a private item makes its value from its text, and each other item takes its text from the protected
 * values. An item without a text gives an empty text, so a placeholder never gives {@code null}. The object is for the
 * thread that builds 1 request, and it holds the protected values, so it lives no longer than that request.
 * <p>
 * A computed item is a private item whose text is not a step reference. Its value is its text with the value of each
 * item that a placeholder of the text names, also of another computed item, and with each escape as its character. With
 * {@code encode="base64"}, the value is the Base64 form (RFC 4648, section 4, with padding) of the UTF-8 bytes of that
 * text: the encoding comes last. The class makes the value of an item only when a placeholder names it, and it makes
 * it 1 time, because the value does not change during 1 request. A step item is a private item whose text is 1 step
 * reference. Its value is the text that its step reference found in the response of its authentication step, which the
 * caller gives with the step values; a step item without a step value gives an empty text. A placeholder of a step item
 * counts as each other placeholder, and the text of the step item never goes through the reader of the placeholders.
 * <p>
 * A small invoker could otherwise make a value of gigabytes, for example with items that each name the next item 2
 * times, or overflow the stack with a long sequence of items that each name the next one. So the class limits 2
 * things, and a value above a limit gives an {@link ItemLimitException} whose message holds no part of a value or of a
 * text:
 * <ul>
 * <li>A sequence of computed items, in which each item names the next item through a placeholder, has
 * {@value #MAX_SEQUENCE_LENGTH} computed items or less. The class counts the items on the way down, so it refuses a
 * longer sequence before it reaches the end, and it counts the items below an item that it made before, so the limit
 * does not depend on the order of the placeholders.</li>
 * <li>The characters that the class counts are {@value RequestLimits#MAX_CHARACTERS} or less in total, or the limit of
 * the caller. It counts each value that a placeholder gets, each time that a placeholder gets it, in each place of the
 * request and in the text of a computed item, so the value of a computed item counts again for each placeholder that
 * names it, and public and protected values count too. It also counts each copy of the value of a path parameter that
 * goes into the URL, as the copy goes in ({@link #counted}). The class compares the count with the limit before a value
 * or a copy goes into a text. It refuses the text of a computed item above the limit before it encodes it. It counts
 * nothing else: the 1 encoded form of the value of a path or query parameter, which can be up to 9 times longer than
 * its counted value, and the address comparison before the build, which uses the public values alone and counts them
 * itself against {@value RequestLimits#MAX_CHARACTERS} characters ({@link RequestAddress#of}), are outside the count.</li>
 * </ul>
 * After an exception, the object can still give the value of another item. The characters stay counted, so above the limit
 * of the characters each later value that is not empty gives the exception again.
 */
public final class ItemValues {

	/** The most computed items in a sequence in which each item names the next one through a placeholder. */
	public static final int MAX_SEQUENCE_LENGTH = 100;

	private static final String PUBLIC = "public";

	private static final String PRIVATE = "private";

	private static final String BASE64 = "base64";

	private final SharedConnector connector;

	private final Map<String, String> protectedValues;

	private final Map<String, String> stepValues;

	private final long maxCharacters;

	/** The private items that the class made, by item name. */
	private final Map<String, MadeValue> made = new HashMap<>();

	/** The characters that the placeholders got until now. */
	private long characters;

	/** The number of computed items that the class makes now, 1 inside the other. */
	private int depth;

	/**
	 * The length of the longest sequence of computed items below the item that the class makes now, which the
	 * placeholders of its text got until now.
	 */
	private int sequenceBelow;

	/**
	 * @param connector       the items and the public values of the connector; the access of each item decides where its
	 *                        value comes from, and the text and the encode of a private item give its value
	 * @param protectedValues the text of each protected item of the connector, by item name; an item that the connector
	 *                        lacks takes its text from here
	 * @param stepValues      the value of each step item, by item name; a step item that it lacks has an empty text
	 */
	public ItemValues(SharedConnector connector, Map<String, String> protectedValues, Map<String, String> stepValues) {
		this(connector, protectedValues, stepValues, RequestLimits.MAX_CHARACTERS);
	}

	/**
	 * The values with another limit of the characters. The other parameters are the ones of
	 * {@link #ItemValues(SharedConnector, Map, Map)}.
	 *
	 * @param maxCharacters the most characters that the class counts
	 */
	ItemValues(SharedConnector connector, Map<String, String> protectedValues, Map<String, String> stepValues,
			long maxCharacters) {
		this.connector = connector;
		this.protectedValues = protectedValues;
		this.stepValues = stepValues;
		this.maxCharacters = maxCharacters;
	}

	/**
	 * @param name the item name of a placeholder
	 * @return the value of the item; an empty text when the item has none
	 * @throws ItemLimitException       when a sequence of computed items is longer than the limit, and when the characters
	 *                                  that the class counts are above the limit
	 * @throws IllegalArgumentException when the text of a computed item has an incorrect placeholder, or when its
	 *                                  {@code encode} is not {@code base64}; the message holds no part of a value or of a
	 *                                  text
	 */
	public String valueOf(String name) {
		return counted(textOf(name));
	}

	/**
	 * Counts a text that goes into the request: the value that a placeholder gets, or a copy of the value of a path
	 * parameter, as it goes into the URL. The count is the same for both, and it comes before the text goes anywhere.
	 *
	 * @param text the text; it is not changed
	 * @return the same text
	 * @throws ItemLimitException when the characters that the class counted, with this text, are above the limit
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

	/** The value of a private item: made at the first placeholder that names the item, the same for each later one. */
	private String privateValue(ConfigItem item) {
		MadeValue known = made.get(item.name());
		if (known == null) {
			known = make(item);
			made.put(item.name(), known);
		}
		if (depth + known.sequence() > MAX_SEQUENCE_LENGTH) {
			throw new ItemLimitException(ItemLimitException.Limit.SEQUENCE);
		}
		sequenceBelow = Math.max(sequenceBelow, known.sequence());
		return known.value();
	}

	/**
	 * The value of a private item from its text, with the length of the sequence of computed items that it starts. The
	 * count of the items on the way down stops the work at the first item above the limit.
	 */
	private MadeValue make(ConfigItem item) {
		String text = item.value();
		if (text == null) {
			return new MadeValue("", 0);
		}
		if (PlaceholderText.examine(text, Set.of()) == PlaceholderText.Outcome.STEP_REFERENCE) {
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
			// The placeholder that named the item counts its value next, and the encoded form is never shorter than the
			// text, so a text above the limit is refused here, before the encoding makes a second copy of it.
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

	/** The text as it is without an {@code encode}, else its encoding; the invoker format has only {@code base64}. */
	private static String encoded(String text, String encode) {
		if (encode == null) {
			return text;
		}
		if (!BASE64.equals(encode)) {
			throw new IllegalArgumentException("An item has an encoding that the invoker format does not have.");
		}
		return Base64.getEncoder().encodeToString(text.getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * The value of a private item that the class made.
	 *
	 * @param value    the value; the step value of a step item, empty for a step item without one and for an item
	 *                 without a text
	 * @param sequence the number of computed items in the longest sequence that starts with this item; 0 for a step
	 *                 item and for an item without a text, which are no computed items
	 */
	private record MadeValue(String value, int sequence) {

		/** Only the sequence: a log line can show a record, and the value can hold a credential. */
		@Override
		public String toString() {
			return "MadeValue[sequence=" + sequence + "]";
		}

	}

}
