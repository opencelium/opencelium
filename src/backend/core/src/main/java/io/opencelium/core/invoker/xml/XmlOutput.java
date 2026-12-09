package io.opencelium.core.invoker.xml;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * The text of 1 XML file in UTF-8, written element by element. A child element stands on its own line with an indent of
 * 2 spaces, apart from the children of an element that has a text: the reader of an invoker file joins all the text
 * that stands directly in an element, so a line break or an indent between its children would become a part of the
 * text.
 * <p>
 * The escape is written here and not taken from the XML writer of the JDK, because that writer leaves a carriage return
 * in a text, and a line break and a tab in an attribute value, as they are. A reader reads the carriage return in a text
 * as a line feed and each of these 3 characters in an attribute value as a space, so they must be character references.
 * Each {@code >} is a reference too, so that the end of a CDATA section never stands in a text.
 * <p>
 * A part that has no value writes nothing: an attribute without a value, and a text that is {@code null} or empty. The
 * caller gives only characters that an XML file can hold; a model of a valid invoker file has no other character. An
 * output is for 1 file, and it is not safe for use by several threads.
 */
final class XmlOutput {

	private static final String INDENT = "  ";

	private static final char LINE_FEED = '\n';

	private final Writer out;

	/** The elements whose end tag is not written yet, the innermost first. */
	private final Deque<OpenElement> open = new ArrayDeque<>();

	/**
	 * @param stream the stream that gets the bytes of the file; the output flushes it at the end of the file and never
	 *               closes it
	 */
	XmlOutput(OutputStream stream) {
		this.out = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8));
	}

	/** Writes the XML declaration, which must come before the first element. */
	void declaration() throws IOException {
		out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
		out.write(LINE_FEED);
	}

	/** Starts an element. The attributes and the text of the element follow, then its children. */
	void start(String name) throws IOException {
		OpenElement parent = open.peek();
		if (parent != null) {
			closeStartTag(parent);
			if (!parent.hasText) {
				newLine(open.size());
			}
			parent.hasChildren = true;
		}
		out.write('<');
		out.write(name);
		open.push(new OpenElement(name));
	}

	/**
	 * Gives the innermost element an attribute. It comes before the text and the children of the element.
	 *
	 * @param value the value of the attribute; {@code null} writes no attribute
	 */
	void attribute(String name, String value) throws IOException {
		if (value == null) {
			return;
		}
		out.write(' ');
		out.write(name);
		out.write("=\"");
		escape(value, true);
		out.write('"');
	}

	/**
	 * Gives the innermost element its text. It comes before the children of the element.
	 *
	 * @param text the text; {@code null} and the empty text write nothing
	 */
	void text(String text) throws IOException {
		if (text == null || text.isEmpty()) {
			return;
		}
		OpenElement element = open.element();
		closeStartTag(element);
		escape(text, false);
		element.hasText = true;
	}

	/** Ends the innermost element: an element without a text and a child has the form {@code <name/>}. */
	void end() throws IOException {
		OpenElement element = open.pop();
		if (!element.startTagClosed) {
			out.write("/>");
			return;
		}
		if (element.hasChildren && !element.hasText) {
			newLine(open.size());
		}
		out.write("</");
		out.write(element.name);
		out.write('>');
	}

	/** Ends the file with a line break and flushes the stream. All elements must be ended. */
	void finish() throws IOException {
		out.write(LINE_FEED);
		out.flush();
	}

	private void closeStartTag(OpenElement element) throws IOException {
		if (!element.startTagClosed) {
			out.write('>');
			element.startTagClosed = true;
		}
	}

	private void newLine(int depth) throws IOException {
		out.write(LINE_FEED);
		for (int level = 0; level < depth; level++) {
			out.write(INDENT);
		}
	}

	private void escape(String value, boolean inAttribute) throws IOException {
		for (int i = 0; i < value.length(); i++) {
			char character = value.charAt(i);
			String reference = reference(character, inAttribute);
			if (reference == null) {
				out.write(character);
			}
			else {
				out.write(reference);
			}
		}
	}

	/**
	 * @return the reference that stands for the character; {@code null} when the character stands as it is. A line feed
	 *         and a tab stay in a text, where a reader keeps them, and are references in an attribute value, where a
	 *         reader would turn them into a space.
	 */
	private static String reference(char character, boolean inAttribute) {
		return switch (character) {
			case '&' -> "&amp;";
			case '<' -> "&lt;";
			case '>' -> "&gt;";
			case '\r' -> "&#13;";
			case '"' -> inAttribute ? "&quot;" : null;
			case '\n' -> inAttribute ? "&#10;" : null;
			case '\t' -> inAttribute ? "&#9;" : null;
			default -> null;
		};
	}

	/** An element whose end tag is not written yet. */
	private static final class OpenElement {

		private final String name;

		/** {@code true} when the {@code >} of the start tag is written, which the first text or child element does. */
		private boolean startTagClosed;

		private boolean hasText;

		private boolean hasChildren;

		OpenElement(String name) {
			this.name = name;
		}

	}

}
