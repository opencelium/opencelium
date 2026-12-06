package io.opencelium.common.invoker;

/**
 * The 2 files of the invoker format, derived from its description: the XSD file of the XML form and the JSON schema of
 * the JSON form. The repository holds both files, and a test compares them with the derived texts, so that a file
 * never differs from the check.
 */
final class InvokerFormatFiles {

	private InvokerFormatFiles() {
	}

	/**
	 * XSD 1.0 cannot give child elements in any order with a count, so the XSD file is less strict than the check.
	 *
	 * @param format the description of the format
	 * @return the text of the XSD file of the XML form
	 */
	static String xsd(InvokerFormat format) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

	/**
	 * @param format the description of the format
	 * @return the text of the JSON schema of the JSON form, in the dialect 2020-12
	 */
	static String jsonSchema(InvokerFormat format) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
