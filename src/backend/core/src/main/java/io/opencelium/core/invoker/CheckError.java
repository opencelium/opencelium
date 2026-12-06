package io.opencelium.core.invoker;

/**
 * 1 error of the check result of an invoker file. The error code gives the fixed message, so an error holds no text
 * of the XML parser.
 *
 * @param line the line number of the error in the file, from 1
 * @param path the element path of the error in the XPath form, for example {@code /invoker/name}: for a syntax
 *             error the innermost element that is open at the error. {@code null} for an error where no element is
 *             open, for example a document type definition before the root element, or a second root element
 * @param code the error code
 */
record CheckError(int line, String path, CheckErrorCode code) {

}
