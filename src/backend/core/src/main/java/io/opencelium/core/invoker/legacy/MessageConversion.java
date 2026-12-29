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

	MessageConversion(Set<String> itemNames, ConversionWarnings warnings, SizeLimit limit) {
		this.headers = new HeaderConversion(itemNames);
		this.bodies = new BodyConversion(itemNames, warnings, limit);
		this.warnings = warnings;
	}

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

		boolean replaces(XmlElement child) {
			return child == oldHeader || child == oldBody;
		}

		/** @return the converted element in its place; {@code null} when the old element gives none */
		XmlElement replacement(XmlElement child) {
			return child == oldHeader ? headers : body;
		}

	}

}
