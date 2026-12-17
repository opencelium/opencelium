package io.opencelium.execution.request;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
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
 * things, and a request above a limit gives an {@link IllegalArgumentException} whose message holds no part of a value
 * or of a text:
 * <ul>
 * <li>A sequence of computed items, in which each item names the next item through a placeholder, has
 * {@value #MAX_SEQUENCE_LENGTH} computed items or less. The class counts the items on the way down, so it refuses a
 * longer sequence before it reaches the end, and it counts the items below an item that it made before, so the limit
 * does not depend on the order of the placeholders.</li>
 * <li>The characters that the class counts are {@value #MAX_CHARACTERS} or less in total. It counts each value that a
 * placeholder gets, each time that a placeholder gets it, in each place of the request and in the text of a computed
 * item, so the value of a computed item counts again for each placeholder that names it, and public and protected
 * values count too. It also counts each copy of the value of a path parameter that goes into the URL, as the copy
 * goes in ({@link #counted}). The class compares the count with the limit before a value or a copy goes into a text.
 * It refuses the text of a computed item above the limit before it encodes it. It counts nothing else: the 1 encoded
 * form of the value of a path or query parameter, which can be up to 9 times longer than its counted value, and the
 * address comparison before the build, which uses the public values alone and counts them itself against the same
 * limit ({@link RequestAddress#of}), are outside the count.</li>
 * </ul>
 */
final class ItemValues {

	/** The most computed items in a sequence in which each item names the next one through a placeholder. */
	static final int MAX_SEQUENCE_LENGTH = 100;

	/**
	 * The most characters that the values of the placeholders and the copies of the path parameter values of 1 request
	 * give in total: 10 MiB of characters.
	 */
	static final long MAX_CHARACTERS = 10_485_760;

	private static final String PUBLIC = "public";

	private static final String PRIVATE = "private";

	private static final String BASE64 = "base64";

	private final Map<String, ConfigItem> items = new HashMap<>();

	private final Map<String, String> publicValues;

	private final Map<String, String> protectedValues;

	private final Map<String, String> stepValues;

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
	 * @param config          the items of the config of the invoker; the access of each item decides where its value
	 *                        comes from, and the text and the encode of a private item give its value
	 * @param publicValues    the text of each public item of the connector, by item name
	 * @param protectedValues the text of each protected item of the connector, by item name; an item that the config
	 *                        lacks takes its text from here
	 * @param stepValues      the value of each step item, by item name; a step item that it lacks has an empty text
	 */
	ItemValues(List<ConfigItem> config, Map<String, String> publicValues, Map<String, String> protectedValues,
			Map<String, String> stepValues) {
		config.forEach(item -> items.putIfAbsent(item.name(), item));
		this.publicValues = publicValues;
		this.protectedValues = protectedValues;
		this.stepValues = stepValues;
	}

	/**
	 * @param name the item name of a placeholder
	 * @return the value of the item; an empty text when the item has none
	 * @throws IllegalArgumentException when a sequence of computed items is longer than the limit, when the characters
	 *                                  that the class counts are above the limit, when the text of a computed item has
	 *                                  an incorrect placeholder, or when its {@code encode} is not {@code base64}; the
	 *                                  message holds no part of a value or of a text
	 */
	String valueOf(String name) {
		return counted(textOf(name));
	}

	/**
	 * Counts a text that goes into the request: the value that a placeholder gets, or a copy of the value of a path
	 * parameter, as it goes into the URL. The count is the same for both, and it comes before the text goes anywhere.
	 *
	 * @param text the text; it is not changed
	 * @return the same text
	 * @throws IllegalArgumentException when the characters that the class counted, with this text, are above the limit;
	 *                                  the message holds no part of the text
	 */
	String counted(String text) {
		characters += text.length();
		if (characters > MAX_CHARACTERS) {
			throw tooManyCharacters();
		}
		return text;
	}

	private String textOf(String name) {
		ConfigItem item = items.get(name);
		if (item != null && PRIVATE.equals(item.access())) {
			return privateValue(item);
		}
		String text = item != null && PUBLIC.equals(item.access()) ? publicValues.get(name)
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
			throw sequenceTooLong();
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
			throw sequenceTooLong();
		}
		int sequenceOfTheCaller = sequenceBelow;
		sequenceBelow = 0;
		depth++;
		String replaced = PlaceholderText.replacePlaceholders(text, this::valueOf);
		depth--;
		// The placeholder that named the item counts its value next, and the encoded form is never shorter than the
		// text, so a text above the limit is refused here, before the encoding makes a second copy of it.
		if (characters + replaced.length() > MAX_CHARACTERS) {
			throw tooManyCharacters();
		}
		MadeValue madeValue = new MadeValue(encoded(replaced, item.encode()), sequenceBelow + 1);
		sequenceBelow = sequenceOfTheCaller;
		return madeValue;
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

	/** The message names no part of a value. */
	private static IllegalArgumentException tooManyCharacters() {
		return new IllegalArgumentException(
				"The values of a request have more than " + MAX_CHARACTERS + " characters.");
	}

	/** The message names no item and no part of a value. */
	private static IllegalArgumentException sequenceTooLong() {
		return new IllegalArgumentException(
				"A sequence of computed items, in which each item names the next one, has more than "
						+ MAX_SEQUENCE_LENGTH + " items.");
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
