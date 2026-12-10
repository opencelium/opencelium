package io.opencelium.core.invoker.legacy;

import java.util.Set;
import java.util.function.UnaryOperator;

import io.opencelium.core.invoker.WarningCode;
import io.opencelium.core.invoker.XmlElement;

/**
 * The conversion of the old element {@code request} of an operation. The element {@code method} gives the attribute
 * {@code method}, and the element {@code endpoint} gives the attribute {@code url} and the element {@code params}, which
 * {@link UrlConversion} makes; the parameters stand where the endpoint stood. When a path parameter name had a character
 * that is not permitted, the old endpoint gets 1 warning. Another child element, for example a header or a body, stays as
 * it is. When the old request has more than 1 element {@code method} or {@code endpoint}, the first one gives the
 * attribute, and each other one stays as it is.
 * <p>
 * The text of the method and of the endpoint has no space at its start and at its end. A conversion makes 1 object: it
 * holds the warnings and the count of its file.
 */
final class RequestConversion {

	private static final String REQUEST = "request";

	private static final String METHOD = "method";

	private static final String ENDPOINT = "endpoint";

	private static final String PARAMS = "params";

	private static final String URL = "url";

	private final Set<String> itemNames;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	/**
	 * @param itemNames the names of the items of the old file; the conversion keeps a copy that nobody changes
	 * @param warnings  the collector of the warnings of the file
	 * @param limit     the count of the bytes that the conversion adds to the XML form
	 */
	RequestConversion(Set<String> itemNames, ConversionWarnings warnings, SizeLimit limit) {
		this.itemNames = Set.copyOf(itemNames);
		this.warnings = warnings;
		this.limit = limit;
	}

	/**
	 * @param old     the old element {@code request}
	 * @param oldPath the element path of the old request
	 * @return the element {@code request} of the converted invoker; incomplete when the count passed the size limit
	 */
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
		for (XmlElement part : old.children()) {
			if (part == endpoint && !url.params().isEmpty()) {
				request.child(params(endpoint, url));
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
