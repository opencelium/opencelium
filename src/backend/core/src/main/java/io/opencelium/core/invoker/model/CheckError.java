package io.opencelium.core.invoker.model;

/**
 * 1 error of the check result of an invoker file. The error code gives the fixed message, so an error holds no text
 * of the XML parser.
 *
 * @param line the line number of the error in the file, from 1; {@code null} for an error about the whole file, for
 *             example a file above the size limit
 * @param path the element path of the error in the XPath form, for example {@code /invoker/name}: for a syntax
 *             error the innermost element that is open at the error. {@code null} for an error where no element is
 *             open, for example a document type definition before the root element, or a second root element
 * @param code the error code
 */
public record CheckError(Integer line, String path, CheckErrorCode code) {

	/** @return an error about the whole file, without a line number and without an element path */
	public static CheckError ofFile(CheckErrorCode code) {
		return new CheckError(null, null, code);
	}

}
