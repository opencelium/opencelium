package io.opencelium.core.invoker.legacy;

import java.util.Set;

import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The conversion of the headers and the body of 1 old request, {@code success} or {@code fail}. The 2 parts depend on
 * each other: the item {@code Content-Type} of the old header gives the media type of the body, and the item of a request
 * without a body goes away with the warning {@code content-type-header-removed}. The first old element {@code header} and
 * the first old element {@code body} are converted, by {@link HeaderConversion} and {@link BodyConversion}; each other one
 * stays as it is, so that the check names it.
 * <p>
 * A conversion makes 1 object: it holds the conversions of the headers and of the bodies of its file.
 */
final class MessageConversion {

	private static final String HEADER = "header";

	private static final String BODY = "body";

	private final HeaderConversion headers;

	private final BodyConversion bodies;

	private final ConversionWarnings warnings;

	/**
	 * @param itemNames the names of the items of the old file
	 * @param warnings  the collector of the warnings of the file
	 * @param limit     the count of the bytes that the conversion adds to the XML form
	 */
	MessageConversion(Set<String> itemNames, ConversionWarnings warnings, SizeLimit limit) {
		this.headers = new HeaderConversion(itemNames);
		this.bodies = new BodyConversion(itemNames, warnings, limit);
		this.warnings = warnings;
	}

	/**
	 * @param old     the old element {@code request}, {@code success} or {@code fail}
	 * @param oldPath the element path of the old element, in the XPath form
	 * @param request {@code true} for the old {@code request}, which has no header {@code Content-Type} in the converted
	 *                invoker when it has no body
	 * @return the converted headers and body, with the old elements that they replace
	 */
	Message convert(XmlElement old, String oldPath, boolean request) {
		XmlElement oldHeader = old.child(HEADER);
		XmlElement oldBody = old.child(BODY);
		HeaderConversion.Headers convertedHeaders = oldHeader == null ? HeaderConversion.Headers.NONE
				: headers.convert(oldHeader);
		XmlElement body = oldBody == null ? null
				: bodies.convert(oldBody, oldPath + "/" + BODY, convertedHeaders.mediaType(), request);
		if (request && body == null) {
			for (HeaderConversion.ContentTypeItem item : convertedHeaders.contentTypeItems()) {
				warnings.add(item.item(), () -> item.path(oldPath + "/" + HEADER), WarningCode.CONTENT_TYPE_HEADER_REMOVED);
			}
		}
		return new Message(oldHeader, convertedHeaders.element(), oldBody, body);
	}

	/**
	 * The converted headers and body of 1 old part.
	 *
	 * @param oldHeader the old element {@code header} that {@code headers} replaces; {@code null} when there is none
	 * @param headers   the element {@code headers}; {@code null} when no header is left
	 * @param oldBody   the old element {@code body} that {@code body} replaces; {@code null} when there is none
	 * @param body      the element {@code body}; {@code null} when the old body gives none
	 */
	record Message(XmlElement oldHeader, XmlElement headers, XmlElement oldBody, XmlElement body) {

		/** @return {@code true} when the old child element is one that this message converts */
		boolean replaces(XmlElement child) {
			return child == oldHeader || child == oldBody;
		}

		/**
		 * @param child an old child element that {@link #replaces} accepts
		 * @return the converted element in its place; {@code null} when the old element gives none
		 */
		XmlElement replacement(XmlElement child) {
			return child == oldHeader ? headers : body;
		}

	}

}
