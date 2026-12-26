package io.opencelium.execution.path;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.io.Writer;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamWriteConstraints;
import com.fasterxml.jackson.core.exc.StreamConstraintsException;

/**
 * The JSON library with the settings of a run. {@link #BODIES} reads the body of a response. {@link #textOf} writes a
 * JSON value as its compact JSON text, and {@link #valueOf} reads that text again: a run keeps a value in this form. The
 * value keeps its JSON type and each digit, and each value that a body can have has such a text.
 * <p>
 * {@link #read} and {@link #write} do the same for a caller with its own limits, for example for a calculation. The text
 * that {@link #read} gets has the rules of a body.
 * <p>
 * No exception of the library is kept, because its message can hold a part of a value.
 */
public final class RunJson {

	/**
	 * The digits of a number that a body can have. The time to read or to write a longer one grows with the square of the
	 * digits, and no check can stop it.
	 */
	private static final int MAX_DIGITS = 1000;

	/**
	 * A body can have a name or a text of each length, because the size of the body limits them. Equal names of 2 objects
	 * are not 1 shared text: the table for shared names keeps the names of a response after the end of the run, and it
	 * refuses a body in which many names have 1 hash code.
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
	 * The levels of a value that a run keeps. The list that a path gives is 1 level around the values of a body, and each
	 * LOOP around a node can add the list of its rounds, so a value can have some levels more than a body. The read and
	 * the write of a value call themselves for each level. Without a limit, a value with very many levels would use the
	 * full stack of the thread.
	 */
	static final int MAX_VALUE_DEPTH = ResponseDocuments.MAX_JSON_DEPTH + 100;

	/**
	 * The read and the write have 1 limit of the levels, so each text that this class writes can be read. The digits have
	 * no limit here. The text of a number can have more digits than the number in the body, for example for zeros after
	 * the point or in the exponent.
	 */
	private static final JsonFactory VALUES = BODIES.rebuild()
		.streamReadConstraints(BODIES.streamReadConstraints()
			.rebuild()
			.maxNestingDepth(MAX_VALUE_DEPTH)
			.maxNumberLength(Integer.MAX_VALUE)
			.build())
		.streamWriteConstraints(StreamWriteConstraints.builder().maxNestingDepth(MAX_VALUE_DEPTH).build())
		.build();

	/**
	 * The levels of a text that is only examined. The examination does not call itself for each level, so this limit is
	 * only for the memory of the reader.
	 */
	private static final int MAX_EXAMINED_DEPTH = 100_000;

	private static final JsonFactory EXAMINED = VALUES.rebuild()
		.streamReadConstraints(
				VALUES.streamReadConstraints().rebuild().maxNestingDepth(MAX_EXAMINED_DEPTH).build())
		.build();

	/** The most characters of 1 text. A longer Java text is not always possible: 1 character can need 2 bytes. */
	public static final int MAX_CHARACTERS = 1_000_000_000;

	private static final char EXPONENT = 'E';

	/** The writer escapes each control character in a name and in a text, so no JSON text has this character. */
	private static final char NO_JSON_CHARACTER = '\0';

	private RunJson() {
	}

	/**
	 * Writes a value that goes out in a request, for example the body of a node. The size of a workflow limits the values
	 * of the workflow in it, and each value of the run in it had the limits of its own evaluation. So the text needs no
	 * other limit, and the calling thread writes it.
	 *
	 * @param value the JSON value, as {@link PathValue.Found} describes it
	 * @return the compact JSON text of the value; empty when the value has more than {@value #MAX_VALUE_DEPTH} levels
	 */
	public static Optional<String> textOf(Object value) {
		StringWriter text = new StringWriter();
		return isWritten(value, text, RunJson::keptTextOf) ? Optional.of(text.toString()) : Optional.empty();
	}

	/**
	 * Writes a value. The value of a path can name 1 part of the body many times, for example with {@code $..*}, and its
	 * text has that part each time. So the text can be much larger than the body, and the guard limits it.
	 *
	 * @param value the JSON value, as {@link PathValue.Found} describes it
	 * @param guard the limits of the evaluation, of the thread that calls the method
	 * @return the compact JSON text of the value; empty when the value has more than {@value #MAX_VALUE_DEPTH} levels
	 * @throws PathTimeLimitException   when the time limit ends before the end of the text
	 * @throws PathMemoryLimitException when the memory limit ends before the end of the text
	 */
	static Optional<String> textOf(Object value, EvaluationGuard guard) {
		return textOf(value, Long.MAX_VALUE, guard);
	}

	/**
	 * Writes a value as {@link #textOf(Object, EvaluationGuard)} does, but only until the text is too large. The memory of
	 * a much larger value is not used.
	 *
	 * @param maxCharacters the most characters that the text can have
	 * @throws PathSizeLimitException when the text has more characters
	 */
	static Optional<String> textOf(Object value, long maxCharacters, EvaluationGuard guard) {
		GuardedText text = new GuardedText(maxCharacters, guard);
		return isWritten(value, text, RunJson::keptTextOf) ? Optional.of(text.complete()) : Optional.empty();
	}

	/**
	 * Writes a value as {@link #textOf(Object, EvaluationGuard)} does, and divides the text at 1 number in it.
	 *
	 * @param value the JSON value of a body with this number in it 1 time
	 * @param place the number, which is found by its identity. It is no part of the 2 texts.
	 * @param guard the limits of the evaluation, of the thread that calls the method
	 * @return the text before the number and the text after it
	 * @throws PathTimeLimitException   when the time limit ends before the end of the text
	 * @throws PathMemoryLimitException when the memory limit ends before the end of the text
	 */
	static PageReading.Around textAround(Object value, Number place, EvaluationGuard guard) {
		GuardedText writer = new GuardedText(Long.MAX_VALUE, guard);
		// The writer accepts more levels than a body has, so the text is always complete.
		isWritten(value, writer, number -> number == place ? String.valueOf(NO_JSON_CHARACTER) : keptTextOf(number));
		String text = writer.complete();
		guard.checkBefore(2L * text.length());
		int divided = text.indexOf(NO_JSON_CHARACTER);
		return new PageReading.Around(text.substring(0, divided), text.substring(divided + 1));
	}

	/**
	 * Writes a value as its compact JSON text for a caller that has its own limits and its own form of a number.
	 *
	 * @param value   the JSON value, as {@link PathValue.Found} describes it
	 * @param text    gets the text in its parts, each with some thousand characters or less. So the caller can check its
	 *                limits before it keeps the next part. An exception of the caller ends the write, and it passes.
	 * @param numbers gives the text of each number, for example without an exponent. An exception of it passes too.
	 * @return {@code false} when the value has more than {@value #MAX_VALUE_DEPTH} levels; the text is then incomplete
	 */
	public static boolean write(Object value, Writer text, Function<Number, String> numbers) {
		return isWritten(value, text, numbers);
	}

	/**
	 * @param text    gets the JSON text in its parts
	 * @param numbers gives the text of each number
	 * @return {@code false} when the value has more than {@value #MAX_VALUE_DEPTH} levels; the text is then incomplete
	 */
	private static boolean isWritten(Object value, Writer text, Function<Number, String> numbers) {
		try (JsonGenerator generator = VALUES.createGenerator(text)) {
			write(value, generator, numbers);
		}
		catch (StreamConstraintsException tooDeep) {
			// The writer has no other limit than the one of the levels.
			return false;
		}
		catch (IOException failure) {
			throw new IllegalStateException("The JSON text of a value was not written.");
		}
		return true;
	}

	/**
	 * Reads a JSON text by the rules of a body, for a caller that has its own limits: the levels and the digits of a body
	 * have a limit, and the last member with a name counts.
	 *
	 * @param text  gives the text in its parts, each with some thousand characters or less. So the caller can check its
	 *              time before each part. An exception of the caller ends the read, and it passes.
	 * @param check checks the memory of the value
	 * @return the value, or why the text gives none
	 */
	public static JsonReadResult read(Reader text, JsonReadCheck check) {
		try (JsonParser parser = BODIES.createParser(text)) {
			return ResponseDocuments.read(parser, JsonObject::new, JsonArray::new, check);
		}
		catch (IOException | NumberFormatException unreadable) {
			return new JsonReadResult.NoJson();
		}
	}

	/**
	 * Examines a text and keeps no value of it, so it needs little memory. The limits of a body apply only when a caller
	 * reads the value. The caller can be a virtual thread, because it pauses for the other runs.
	 *
	 * @param text a text from outside the engine, for example the result of a script
	 * @return {@code true} when the text is exactly 1 JSON value with {@value #MAX_EXAMINED_DEPTH} levels or less
	 */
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

	/**
	 * Reads a text of {@link #textOf} without a limit, so the calling thread can be a virtual thread.
	 *
	 * @param text a text with {@value EvaluationGuard#LONG_TEXT} characters or less
	 * @return the value, in new objects and arrays
	 */
	static Object valueOf(String text) {
		return valueOf(new StringReader(text), _ -> {
			// A short text needs little memory.
		});
	}

	/**
	 * Reads a text of {@link #textOf} in the limits of an evaluation.
	 *
	 * @param guard the limits of the evaluation, of the thread that calls the method
	 * @return the value, in new objects and arrays
	 * @throws PathTimeLimitException   when the time limit ends before the end of the text
	 * @throws PathMemoryLimitException when the memory limit ends before the end of the text
	 */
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

	/** The method calls itself for each level, and the writer stops it at the limit of the levels. */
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
	 * Gives the text of a number in a kept value. The text form of Java puts a point after the first digit of a number with
	 * an exponent. The exponent is then larger than the one in the body, and can be too large for each reader. Here, the
	 * exponent stays the one of the last digit.
	 */
	private static String keptTextOf(Number number) {
		String text = number.toString();
		return number instanceof BigDecimal decimal && text.indexOf(EXPONENT) >= 0
				? decimal.unscaledValue().toString() + EXPONENT + -(long) decimal.scale() : text;
	}

	/** Gives the JSON reader the text in parts of some thousand characters, and pauses the thread between them. */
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

	/**
	 * Takes the text from the JSON writer, which has no check of its own, and checks the limits of the evaluation at each
	 * part that it gets. A part has some thousand characters.
	 */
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
				// A limit that has ended stays ended, so this check always throws its exception.
				guard.checkNow();
			}
		}

		@Override
		public void flush() {
			// The text is complete after each part.
		}

		@Override
		public void close() {
			// The text has no resource.
		}

		String complete() {
			return text.complete();
		}

	}

}
