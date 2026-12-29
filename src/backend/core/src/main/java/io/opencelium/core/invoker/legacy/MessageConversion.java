package io.opencelium.core.invoker.legacy;

import java.util.Set;

import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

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

	record Message(XmlElement oldHeader, XmlElement headers, XmlElement oldBody, XmlElement body) {

		boolean replaces(XmlElement child) {
			return child == oldHeader || child == oldBody;
		}

		XmlElement replacement(XmlElement child) {
			return child == oldHeader ? headers : body;
		}

	}

}
