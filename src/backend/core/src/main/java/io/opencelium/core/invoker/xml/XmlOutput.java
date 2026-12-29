package io.opencelium.core.invoker.xml;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

final class XmlOutput {

	private static final String INDENT = "  ";

	private static final char LINE_FEED = '\n';

	private final Writer out;

	private final Deque<OpenElement> open = new ArrayDeque<>();

	XmlOutput(OutputStream stream) {
		this.out = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8));
	}

	void declaration() throws IOException {
		out.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>");
		out.write(LINE_FEED);
	}

	void start(String name) throws IOException {
		OpenElement parent = open.peek();
		if (parent != null) {
			closeStartTag(parent);
			// The reader joins all the text of an element, so a line break between its children would become a part of
			// the text.
			if (!parent.hasText) {
				newLine(open.size());
			}
			parent.hasChildren = true;
		}
		out.write('<');
		out.write(name);
		open.push(new OpenElement(name));
	}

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

	void text(String text) throws IOException {
		if (text == null || text.isEmpty()) {
			return;
		}
		OpenElement element = open.element();
		closeStartTag(element);
		escape(text, false);
		element.hasText = true;
	}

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
	 * A reader changes a carriage return in a text to a line feed, and a line break or a tab in an attribute value to a
	 * space. The XML writer of the JDK writes these characters as they are, so it is not used here. {@code >} is a
	 * reference, because a text must not have {@code ]]>}.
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

	private static final class OpenElement {

		private final String name;

		private boolean startTagClosed;

		private boolean hasText;

		private boolean hasChildren;

		OpenElement(String name) {
			this.name = name;
		}

	}

}
