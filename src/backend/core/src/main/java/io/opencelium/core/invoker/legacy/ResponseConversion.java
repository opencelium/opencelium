package io.opencelium.core.invoker.legacy;

import java.util.function.UnaryOperator;

import io.opencelium.core.invoker.model.WarningCode;
import io.opencelium.core.invoker.model.XmlElement;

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

	private static final int STATUS_LENGTH = 3;

	private final MessageConversion messages;

	private final ConversionWarnings warnings;

	private final SizeLimit limit;

	ResponseConversion(MessageConversion messages, ConversionWarnings warnings, SizeLimit limit) {
		this.messages = messages;
		this.warnings = warnings;
		this.limit = limit;
	}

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

	private static boolean isSuccessStatus(String status) {
		return status.length() == STATUS_LENGTH && status.charAt(0) == '2';
	}

}
