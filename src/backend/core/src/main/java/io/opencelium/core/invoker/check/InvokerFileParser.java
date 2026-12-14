package io.opencelium.core.invoker.check;

import java.io.ByteArrayInputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

import javax.xml.XMLConstants;
import javax.xml.stream.Location;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.springframework.stereotype.Component;

import io.opencelium.core.invoker.model.CheckError;
import io.opencelium.core.invoker.model.CheckErrorCode;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The XML reader of an invoker file. It reads the file in 1 pass: it refuses a document type definition, reads no
 * external entity or resource, stops at an element deeper than 64 levels, and builds the element tree. The result is
 * the tree or the 1 error that stopped the read.
 * <p>
 * The reader stops at the first error, so a file has 1 error at most. The line of an error is the line where the
 * reader stands when it finds the error: for an element, that is the line where its start tag ends. The text of an
 * exception of the XML parser can name a part of the file, for example an element or an entity, so only the line
 * number of the exception is used, and the text goes nowhere. The tree makes no judgment: an element that the invoker
 * format does not know is in the tree too.
 */
@Component
class InvokerFileParser {

	/** The deepest level of an element. The root element is at the level 1. */
	static final int MAX_DEPTH = 64;

	/**
	 * @param file the bytes of 1 invoker file
	 * @return the errors of the file; empty when the file is safe and well-formed XML
	 */
	List<CheckError> parse(byte[] file) {
		return switch (read(file)) {
			case ParsedFile.Tree _ -> List.of();
			case ParsedFile.Refused refused -> List.of(refused.error());
		};
	}

	/**
	 * @param file the bytes of 1 invoker file
	 * @return the element tree of the file; the error when the file is not safe and well-formed XML
	 */
	ParsedFile read(byte[] file) {
		OpenElements open = new OpenElements();
		try {
			XMLStreamReader reader = newFactory().createXMLStreamReader(new ByteArrayInputStream(file));
			try {
				while (reader.hasNext()) {
					switch (reader.next()) {
						case XMLStreamConstants.DTD -> {
							return refused(CheckErrorCode.DOCTYPE_NOT_ALLOWED, reader, open);
						}
						case XMLStreamConstants.START_ELEMENT -> {
							open.start(reader);
							if (open.depth() > MAX_DEPTH) {
								return refused(CheckErrorCode.TOO_DEEP, reader, open);
							}
						}
						case XMLStreamConstants.CHARACTERS, XMLStreamConstants.CDATA, XMLStreamConstants.SPACE ->
							open.text(reader.getText());
						case XMLStreamConstants.END_ELEMENT -> open.end();
						default -> {
						}
					}
				}
				return new ParsedFile.Tree(open.root());
			}
			finally {
				reader.close();
			}
		}
		catch (XMLStreamException ex) {
			return new ParsedFile.Refused(
					new CheckError(lineOf(ex.getLocation()), open.path(), CheckErrorCode.SYNTAX_ERROR));
		}
	}

	/**
	 * A factory of the JDK for each file, because a factory is not safe for use by several threads. The reader still
	 * reports a document type definition as an event, and it neither reads an entity nor loads a document type
	 * definition from outside. The access to an external document type definition is also denied, so that the reader
	 * does not load it even if the event handling changes. The reader is not aware of namespaces: the invoker format
	 * has none, so a name with a prefix stays 1 name, and a later check refuses it.
	 */
	private static XMLInputFactory newFactory() {
		XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
		factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
		factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
		factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, false);
		factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
		return factory;
	}

	private static ParsedFile refused(CheckErrorCode code, XMLStreamReader reader, OpenElements open) {
		return new ParsedFile.Refused(new CheckError(lineOf(reader.getLocation()), open.path(), code));
	}

	/** The line from 1; 1 also when the reader gives no position. */
	private static int lineOf(Location location) {
		return location == null ? 1 : Math.max(1, location.getLineNumber());
	}

	/**
	 * The elements that are open while the reader goes through the file, the root element first, and the root element
	 * when it has closed. An element becomes an {@link XmlElement} when it closes, and then it is part of its parent.
	 * At an exception the elements that are still open are the elements of the error path.
	 */
	private static final class OpenElements {

		private final Deque<Open> open = new ArrayDeque<>();

		private XmlElement root;

		/** The number of the next start tag. */
		private int nextOrder;

		int depth() {
			return open.size();
		}

		void start(XMLStreamReader reader) {
			int count = reader.getAttributeCount();
			String[] attributes = new String[2 * count];
			for (int i = 0; i < count; i++) {
				attributes[2 * i] = reader.getAttributeLocalName(i);
				String value = reader.getAttributeValue(i);
				attributes[2 * i + 1] = value.isEmpty() ? "" : value;
			}
			open.addLast(new Open(reader.getLocalName(), lineOf(reader.getLocation()), nextOrder++, attributes));
		}

		/** A text outside the root element is no part of an element; the reader refuses it before. */
		void text(String text) {
			if (!open.isEmpty()) {
				open.getLast().text(text);
			}
		}

		void end() {
			XmlElement element = open.removeLast().build();
			if (open.isEmpty()) {
				root = element;
			}
			else {
				open.getLast().add(element);
			}
		}

		XmlElement root() {
			return root;
		}

		/** The element path in the XPath form, or {@code null} when no element is open. */
		String path() {
			if (open.isEmpty()) {
				return null;
			}
			StringBuilder path = new StringBuilder();
			for (Open element : open) {
				path.append('/').append(element.name);
			}
			return path.toString();
		}

	}

	/** An element while the reader is inside it. */
	private static final class Open {

		private final String name;

		private final int line;

		private final int order;

		private final String[] attributes;

		private StringBuilder text;

		private List<XmlElement> children;

		Open(String name, int line, int order, String[] attributes) {
			this.name = name;
			this.line = line;
			this.order = order;
			this.attributes = attributes;
		}

		void text(String chunk) {
			if (text == null) {
				text = new StringBuilder(chunk.length());
			}
			text.append(chunk);
		}

		void add(XmlElement child) {
			if (children == null) {
				children = new ArrayList<>();
			}
			children.add(child);
		}

		XmlElement build() {
			XmlElement[] childArray = children == null ? new XmlElement[0] : children.toArray(new XmlElement[0]);
			return new XmlElement(name, line, order, attributes, text == null ? "" : text.toString(), childArray);
		}

	}

}
