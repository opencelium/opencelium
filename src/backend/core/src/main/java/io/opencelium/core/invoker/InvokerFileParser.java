package io.opencelium.core.invoker;

import java.io.ByteArrayInputStream;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

import javax.xml.XMLConstants;
import javax.xml.stream.Location;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;

import org.springframework.stereotype.Component;

/**
 * The XML reader of an invoker file. It refuses a document type definition, reads no external entity or resource,
 * and stops at an element deeper than 64 levels.
 * <p>
 * The reader stops at the first error, so a file has 1 error at most. The line of an error is the line where the
 * reader stands when it finds the error: for an element, that is the line where its start tag ends. The text of an
 * exception of the XML parser can name a part of the file, for example an element or an entity, so only the line
 * number of the exception is used, and the text goes nowhere.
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
		Deque<String> open = new ArrayDeque<>();
		try {
			return firstError(file, open).map(List::of).orElse(List.of());
		}
		catch (XMLStreamException ex) {
			return List.of(new CheckError(lineOf(ex.getLocation()), pathOf(open), CheckErrorCode.SYNTAX_ERROR));
		}
	}

	/**
	 * Reads the file event by event until the first error.
	 *
	 * @param open the names of the open elements, the root element first; at an exception it holds the elements that
	 *             are still open at the error
	 */
	private static Optional<CheckError> firstError(byte[] file, Deque<String> open) throws XMLStreamException {
		XMLStreamReader reader = newFactory().createXMLStreamReader(new ByteArrayInputStream(file));
		try {
			while (reader.hasNext()) {
				switch (reader.next()) {
					case XMLStreamConstants.DTD -> {
						return Optional.of(errorAt(CheckErrorCode.DOCTYPE_NOT_ALLOWED, reader, open));
					}
					case XMLStreamConstants.START_ELEMENT -> {
						open.addLast(reader.getLocalName());
						if (open.size() > MAX_DEPTH) {
							return Optional.of(errorAt(CheckErrorCode.TOO_DEEP, reader, open));
						}
					}
					case XMLStreamConstants.END_ELEMENT -> open.removeLast();
					default -> {
					}
				}
			}
			return Optional.empty();
		}
		finally {
			reader.close();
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

	private static CheckError errorAt(CheckErrorCode code, XMLStreamReader reader, Deque<String> open) {
		return new CheckError(lineOf(reader.getLocation()), pathOf(open), code);
	}

	/** The line from 1; 1 also when the reader gives no position. */
	private static int lineOf(Location location) {
		return location == null ? 1 : Math.max(1, location.getLineNumber());
	}

	/** The element path in the XPath form, or {@code null} when no element is open. */
	private static String pathOf(Deque<String> open) {
		return open.isEmpty() ? null : "/" + String.join("/", open);
	}

}
