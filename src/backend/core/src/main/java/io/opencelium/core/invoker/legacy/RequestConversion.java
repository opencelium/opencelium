package io.opencelium.core.invoker.legacy;

import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

final class RequestConversion {

	private static final String REQUEST = "request";

	private static final String METHOD = "method";

	private static final String ENDPOINT = "endpoint";

	private static final String PARAMS = "params";

	private static final String URL = "url";

	private final Set<String> itemNames;

	private final MessageConversion messages;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	RequestConversion(Set<String> itemNames, MessageConversion messages, ConversionWarnings warnings,
			SizeLimit limit) {
		this.itemNames = itemNames;
		this.messages = messages;
		this.warnings = warnings;
		this.limit = limit;
	}

	XmlElement convert(XmlElement old, String oldPath) {
		XmlElement method = old.child(METHOD);
		XmlElement endpoint = old.child(ENDPOINT);
		ElementBuilder request = new ElementBuilder(REQUEST, old.line());
		if (method != null && method.hasText()) {
			request.attribute(METHOD, method.text().strip());
		}
		UrlConversion.Url url = null;
		if (endpoint != null) {
			url = new UrlConversion(endpoint, itemNames, limit).convert();
			request.attribute(URL, url.url());
			if (url.renamed()) {
				warnings.add(endpoint, oldPath + "/" + ENDPOINT, WarningCode.PATH_PARAMETER_RENAMED);
			}
		}
		request.attributesOf(old, UnaryOperator.identity()).text(old.text());
		MessageConversion.Message message = messages.convert(old, oldPath, true);
		for (XmlElement part : old.children()) {
			if (part == endpoint && !url.params().isEmpty()) {
				request.child(params(endpoint, url));
			}
			else if (message.replaces(part)) {
				XmlElement converted = message.replacement(part);
				if (converted != null) {
					request.child(converted);
				}
			}
			else if (part != method && part != endpoint) {
				request.child(part);
			}
		}
		return request.build();
	}

	private static XmlElement params(XmlElement endpoint, UrlConversion.Url url) {
		return new ElementBuilder(PARAMS, endpoint.line()).children(url.params()).build();
	}

}
