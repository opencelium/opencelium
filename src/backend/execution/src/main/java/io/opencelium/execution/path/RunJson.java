package io.opencelium.execution.path;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Function;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamWriteConstraints;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;

/** No exception of the JSON library is kept, because its message can hold a part of a value. */
public final class RunJson {

	/** The time to read or to write a longer number grows with the square of the digits, and no check can stop it. */
	private static final int MAX_DIGITS = 1000;

	/**
	 * Without the table for shared names: it keeps the names of a response after the end of the run, and it refuses a
	 * body in which many names have 1 hash code. The size of the body limits a name and a text.
	 */
	static final JsonFactory BODIES = JsonFactory.builder()
		.streamReadConstraints(StreamReadConstraints.builder()
			.maxNestingDepth(ResponseDocuments.MAX_JSON_DEPTH)
			.maxNumberLength(MAX_DIGITS)
			.maxNameLength(Integer.MAX_VALUE)
			.maxStringLength(Integer.MAX_VALUE)
			.build())
		.disable(JsonFactory.Feature.CANONICALIZE_FIELD_NAMES)
		.build();

	/**
	 * The list of a path is 1 level more than a body, and each LOOP around a node can add the list of its rounds. The
	 * read and the write call themselves for each level, so without a limit they could use the full stack.
	 */
	static final int MAX_VALUE_DEPTH = ResponseDocuments.MAX_JSON_DEPTH + 100;

	/**
	 * The read and the write have 1 limit of the levels, so each written text can be read. The digits have no limit: a
	 * text can have more of them than the number in the body, for example for zeros after the point.
	 */
	private static final JsonFactory VALUES = BODIES.rebuild()
		.streamReadConstraints(BODIES.streamReadConstraints()
			.rebuild()
			.maxNestingDepth(MAX_VALUE_DEPTH)
			.maxNumberLength(Integer.MAX_VALUE)
			.build())
		.streamWriteConstraints(StreamWriteConstraints.builder().maxNestingDepth(MAX_VALUE_DEPTH).build())
		.build();

	/** The examination does not call itself for each level, so this limit is only for the memory of the reader. */
	private static final int MAX_EXAMINED_DEPTH = 100_000;

	private static final JsonFactory EXAMINED = VALUES.rebuild()
		.streamReadConstraints(
				VALUES.streamReadConstraints().rebuild().maxNestingDepth(MAX_EXAMINED_DEPTH).build())
		.build();

	/** A longer Java text is not always possible, because 1 character can need 2 bytes. */
	public static final int MAX_CHARACTERS = 1_000_000_000;

	private static final char EXPONENT = 'E';

	/** The writer escapes each control character in a name and in a text, so no JSON text has this character. */
	private static final char NO_JSON_CHARACTER = '\0';

	private RunJson() {
	}

	/**
	 * The bytes of a JSON text in UTF-8. Half of a character of 2 Java characters has no bytes of its own, so it gets
	 * its escape and a reader of the text finds it again.
	 */
	public static byte[] utf8Of(String json) {
		StringBuilder escaped = new StringBuilder();
		int copied = 0;
		for (int i = 0; i < json.length(); i++) {
			char next = json.charAt(i);
			if (Character.isHighSurrogate(next) && i + 1 < json.length() && Character.isLowSurrogate(json.charAt(i + 1))) {
				i++;
			}
			else if (Character.isSurrogate(next)) {
				escaped.append(json, copied, i).append("\\u").append(Integer.toHexString(next));
				copied = i + 1;
			}
		}
		String text = copied == 0 ? json : escaped.append(json, copied, json.length()).toString();
		return text.getBytes(StandardCharsets.UTF_8);
	}

	/** Without a limit for the size and the time, so only for a value whose parts had their own limits. */
	public static Optional<String> textOf(Object value) {
		StringWriter text = new StringWriter();
		return isWritten(value, text, RunJson::keptTextOf) ? Optional.of(text.toString()) : Optional.empty();
	}

	/**
	 * The size of the text of {@link #textOf(Object)} in UTF-8, without the text; empty for a value with too many
	 * levels.
	 */
	public static OptionalLong utf8BytesOf(Object value) {
		Utf8Count text = new Utf8Count();
		return isWritten(value, text, RunJson::keptTextOf) ? OptionalLong.of(text.bytes) : OptionalLong.empty();
	}

	/** The text can be much larger than the body: a path such as {@code $..*} gives 1 part of it many times. */
	static Optional<String> textOf(Object value, EvaluationGuard guard) {
		return textOf(value, Long.MAX_VALUE, guard);
	}

	static Optional<String> textOf(Object value, long maxCharacters, EvaluationGuard guard) {
		GuardedText text = new GuardedText(maxCharacters, guard);
		return isWritten(value, text, RunJson::keptTextOf) ? Optional.of(text.complete()) : Optional.empty();
	}

	static PageReading.Around textAround(Object value, Number place, EvaluationGuard guard) {
		GuardedText writer = new GuardedText(Long.MAX_VALUE, guard);
		// The writer accepts more levels than a body has, so the text is always complete.
		isWritten(value, writer, number -> number == place ? String.valueOf(NO_JSON_CHARACTER) : keptTextOf(number));
		String text = writer.complete();
		guard.checkBefore(2L * text.length());
		int divided = text.indexOf(NO_JSON_CHARACTER);
		return new PageReading.Around(text.substring(0, divided), text.substring(divided + 1));
	}

	/** {@code false} for a value with too many levels: the text is then incomplete. */
	public static boolean write(Object value, Writer text, Function<Number, String> numbers) {
		return isWritten(value, text, numbers);
	}

	private static boolean isWritten(Object value, Writer text, Function<Number, String> numbers) {
		try (JsonGenerator generator = VALUES.createGenerator(text)) {
			write(value, generator, numbers);
		}
		catch (StreamConstraintsException tooDeep) {
			return false;
		}
		catch (IOException failure) {
			throw new IllegalStateException("The JSON text of a value was not written.");
		}
		return true;
	}

	public static JsonReadResult read(Reader text, JsonReadCheck check) {
		try (JsonParser parser = BODIES.createParser(text)) {
			return ResponseDocuments.read(parser, JsonObject::new, JsonArray::new, check);
		}
		catch (IOException | NumberFormatException unreadable) {
			return new JsonReadResult.NoJson();
		}
	}

	/** {@code true} also for a value above the limits of a body, which apply only when a caller reads the value. */
	public static boolean isValue(String text) {
		try (JsonParser parser = EXAMINED.createParser(new TextWithPauses(text))) {
			if (parser.nextToken() == null) {
				return false;
			}
			parser.skipChildren();
			return parser.nextToken() == null;
		}
		catch (IOException _) {
			return false;
		}
	}

	/** Only for a text that the engine wrote itself, so without a limit. The read lets other runs work. */
	public static Object valueOfAnOwnText(String text) {
		return valueOf(new TextWithPauses(text), _ -> {
		});
	}

	/** Without a limit, so only for a text with {@value EvaluationGuard#LONG_TEXT} characters or less. */
	static Object valueOf(String text) {
		return valueOf(new StringReader(text), _ -> {
		});
	}

	static Object valueOf(String text, EvaluationGuard guard) {
		return valueOf(new ResponseDocuments.GuardedReader(text, guard), ResponseDocuments.checkOf(guard));
	}

	private static Object valueOf(Reader text, JsonReadCheck check) {
		try (JsonParser parser = VALUES.createParser(text)) {
			return ResponseDocuments.valueAt(parser.nextToken(), parser, JsonObject::new, JsonArray::new, check);
		}
		catch (IOException | NumberFormatException failure) {
			throw new IllegalStateException("The JSON text of a value was not read.");
		}
	}

	private static void write(Object value, JsonGenerator text, Function<Number, String> numbers) throws IOException {
		switch (value) {
			case null -> text.writeNull();
			case Map<?, ?> object -> {
				text.writeStartObject();
				for (Map.Entry<?, ?> member : object.entrySet()) {
					text.writeFieldName((String) member.getKey());
					write(member.getValue(), text, numbers);
				}
				text.writeEndObject();
			}
			case List<?> array -> {
				text.writeStartArray();
				for (Object element : array) {
					write(element, text, numbers);
				}
				text.writeEndArray();
			}
			case String string -> text.writeString(string);
			case Boolean truth -> text.writeBoolean(truth);
			case Number number -> text.writeNumber(numbers.apply(number));
			default -> throw new IllegalStateException("The path gave a value that is no JSON value.");
		}
	}

	/**
	 * The text form of Java puts a point after the first digit of a number with an exponent. The exponent is then
	 * larger than the one in the body, and can be too large for each reader. Here, it stays the one of the last digit.
	 */
	private static String keptTextOf(Number number) {
		String text = number.toString();
		return number instanceof BigDecimal decimal && text.indexOf(EXPONENT) >= 0
				? decimal.unscaledValue().toString() + EXPONENT + -(long) decimal.scale() : text;
	}

	private static final class TextWithPauses extends StringReader {

		private final Pauses pauses = new Pauses();

		TextWithPauses(String text) {
			super(text);
		}

		@Override
		public int read(char[] buffer, int offset, int length) throws IOException {
			pauses.letOtherRunsWork();
			return super.read(buffer, offset, length);
		}

	}

	/** A surrogate without its other half gives 1 byte, as in the bytes of a Java text. */
	private static final class Utf8Count extends Writer {

		private long bytes;

		private boolean afterAHighSurrogate;

		@Override
		public void write(char[] buffer, int offset, int length) {
			for (int i = offset; i < offset + length; i++) {
				add(buffer[i]);
			}
		}

		private void add(char next) {
			if (afterAHighSurrogate && Character.isLowSurrogate(next)) {
				// The 2 halves have 4 bytes together, and the first one counted 1 already.
				bytes += 3;
				afterAHighSurrogate = false;
				return;
			}
			afterAHighSurrogate = Character.isHighSurrogate(next);
			bytes += next < 0x80 || Character.isSurrogate(next) ? 1 : next < 0x800 ? 2 : 3;
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}

	}

	private static final class GuardedText extends Writer {

		private final GuardedBuilder text;

		private final long maxCharacters;

		private final EvaluationGuard guard;

		GuardedText(long maxCharacters, EvaluationGuard guard) {
			this.text = new GuardedBuilder(guard);
			this.maxCharacters = maxCharacters;
			this.guard = guard;
		}

		@Override
		public void write(char[] buffer, int offset, int length) {
			if (text.length() > maxCharacters - length) {
				throw new PathSizeLimitException();
			}
			if (text.length() > MAX_CHARACTERS - length) {
				throw new PathMemoryLimitException();
			}
			if (!text.append(buffer, offset, length)) {
				guard.checkNow();
			}
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}

		String complete() {
			return text.complete();
		}

	}

}
