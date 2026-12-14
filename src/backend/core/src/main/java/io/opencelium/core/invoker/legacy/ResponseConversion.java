package io.opencelium.core.invoker.legacy;

import java.util.function.UnaryOperator;

import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

/**
 * The conversion of the old element {@code response} of an operation into {@code responses}. The old {@code success} and
 * {@code fail} each give 1 {@code response}, which keeps the attributes (the status among them), the text, the converted
 * headers and body ({@link MessageConversion}), and each other child element, so that the check names it.
 * <p>
 * When the first {@code success} and the first {@code fail} have the same status, they give 1 response: the response
 * keeps what the {@code success} has, and the headers and the body of the {@code fail} are not in the converted invoker.
 * The status is the status of both. For a success status, the response gets 1 error condition {@code exists="true"} at
 * the old {@code fail} for each path that {@link ErrorConditionPaths} finds. Without such a path, and for a status that is
 * no success status, which permits no error condition, the response has none, and the old {@code fail} gets the warning
 * {@code error-condition-not-found}.
 * <p>
 * A conversion makes 1 object: it holds the conversion of the headers and the bodies of its file.
 */
final class ResponseConversion {

	private static final String RESPONSES = "responses";

	private static final String RESPONSE = "response";

	private static final String SUCCESS = "success";

	private static final String FAIL = "fail";

	private static final String STATUS = "status";

	private static final String BODY = "body";

	private static final String ERROR_IF = "errorIf";

	private static final String PATH = "path";

	private static final String EXISTS = "exists";

	/** The length of a status code and of a range: 1 digit, then 2 digits or {@code XX}. */
	private static final int STATUS_LENGTH = 3;

	private final MessageConversion messages;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	/**
	 * @param messages the conversion of the headers and the bodies
	 * @param warnings the collector of the warnings of the file
	 * @param limit    the count of the bytes that the conversion adds to the XML form
	 */
	ResponseConversion(MessageConversion messages, ConversionWarnings warnings, SizeLimit limit) {
		this.messages = messages;
		this.warnings = warnings;
		this.limit = limit;
	}

	/**
	 * @param old     the old element {@code response}
	 * @param oldPath the element path of the old element, in the XPath form
	 * @return the element {@code responses}; incomplete when the count passed the size limit
	 */
	XmlElement convert(XmlElement old, String oldPath) {
		XmlElement success = old.child(SUCCESS);
		XmlElement fail = old.child(FAIL);
		boolean sameStatus = success != null && fail != null && success.attribute(STATUS) != null
				&& success.attribute(STATUS).equals(fail.attribute(STATUS));
		ElementBuilder responses = new ElementBuilder(RESPONSES, old.line()).attributesOf(old, UnaryOperator.identity())
			.text(old.text());
		for (XmlElement part : old.children()) {
			if (limit.passed()) {
				break;
			}
			if (sameStatus && part == fail) {
				continue;
			}
			if (part.name().equals(SUCCESS) || part.name().equals(FAIL)) {
				String path = oldPath + "/" + part.name();
				responses.child(sameStatus && part == success ? response(part, path, fail, oldPath + "/" + FAIL)
						: response(part, path, null, null));
			}
			else {
				responses.child(part);
			}
		}
		return responses.build();
	}

	/**
	 * @param old      the old {@code success} or {@code fail}
	 * @param fail     the old {@code fail} that shares the response of the old {@code success}; {@code null} for a
	 *                 response that has no old {@code fail} to share
	 * @param failPath the element path of that {@code fail}
	 */
	private XmlElement response(XmlElement old, String oldPath, XmlElement fail, String failPath) {
		MessageConversion.Message message = messages.convert(old, oldPath, false);
		ElementBuilder response = new ElementBuilder(RESPONSE, old.line()).attributesOf(old, UnaryOperator.identity())
			.text(old.text());
		for (XmlElement part : old.children()) {
			if (!message.replaces(part)) {
				response.child(part);
			}
			else if (message.replacement(part) != null) {
				response.child(message.replacement(part));
			}
		}
		if (fail != null) {
			errorConditions(response, old, fail, failPath);
		}
		return response.build();
	}

	/** Gives the response its error conditions, or the old {@code fail} its warning when it has none. */
	private void errorConditions(ElementBuilder response, XmlElement success, XmlElement fail, String failPath) {
		boolean found = false;
		if (isSuccessStatus(fail.attribute(STATUS))) {
			for (String path : new ErrorConditionPaths(limit).find(success.child(BODY), fail.child(BODY))) {
				response.child(new ElementBuilder(ERROR_IF, fail.line()).attribute(PATH, path)
					.attribute(EXISTS, Boolean.TRUE.toString())
					.build());
				found = true;
			}
		}
		if (!found) {
			warnings.add(fail, failPath, WarningCode.ERROR_CONDITION_NOT_FOUND);
		}
	}

	/** @return {@code true} for a status of 3 characters that starts with 2: a code from 200 to 299, and {@code 2XX} */
	private static boolean isSuccessStatus(String status) {
		return status.length() == STATUS_LENGTH && status.charAt(0) == '2';
	}

}
