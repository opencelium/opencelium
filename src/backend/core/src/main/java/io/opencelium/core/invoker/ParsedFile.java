package io.opencelium.core.invoker;

import java.util.Objects;

/**
 * The result of the read of an invoker file: the element tree of a file that is safe and well-formed XML, or the 1
 * error that stopped the read.
 */
sealed interface ParsedFile {

	/**
	 * @param root the root element of the file
	 */
	record Tree(XmlElement root) implements ParsedFile {

		public Tree {
			Objects.requireNonNull(root, "root");
		}

	}

	/**
	 * @param error the document type definition, the depth or the syntax that the reader refused
	 */
	record Refused(CheckError error) implements ParsedFile {

	}

}
