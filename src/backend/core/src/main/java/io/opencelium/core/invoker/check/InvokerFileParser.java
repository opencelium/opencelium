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

@Component
class InvokerFileParser {

	static final int MAX_DEPTH = 64;

	List<CheckError> parse(byte[] file) {
		return switch (read(file)) {
			case ParsedFile.Tree _ -> List.of();
			case ParsedFile.Refused refused -> List.of(refused.error());
		};
	}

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
			// Only the line of the exception: its message can quote a part of the file.
			return new ParsedFile.Refused(
					new CheckError(lineOf(ex.getLocation()), open.path(), CheckErrorCode.SYNTAX_ERROR));
		}
	}

	/**
	 * A new factory for each file, because StAX does not promise that several threads can share one. Without
	 * namespaces, a name with a prefix stays 1 name, which the structure check refuses as unknown.
	 */
	private static XMLInputFactory newFactory() {
		XMLInputFactory factory = XMLInputFactory.newDefaultFactory();
		// The reader still reports a document type definition as an event, which read() refuses. These settings make
		// sure that it expands no entity of the file and loads nothing from outside.
		factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
		factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
		factory.setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, false);
		factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
		return factory;
	}

	private static ParsedFile refused(CheckErrorCode code, XMLStreamReader reader, OpenElements open) {
		return new ParsedFile.Refused(new CheckError(lineOf(reader.getLocation()), open.path(), code));
	}

	private static int lineOf(Location location) {
		return location == null ? 1 : Math.max(1, location.getLineNumber());
	}

	private static final class OpenElements {

		private final Deque<Open> open = new ArrayDeque<>();

		private XmlElement root;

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
