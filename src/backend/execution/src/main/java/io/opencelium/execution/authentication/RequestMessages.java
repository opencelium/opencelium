package io.opencelium.execution.authentication;

import java.util.ArrayList;
import java.util.List;

import io.opencelium.execution.request.RequestOutcome;

/**
 * Here and not in core, because the worker application has no core. A message must hold no protected value, no value of
 * the run or of a response, no header and no body. But a path of the invoker in it can hold a credential in a filter:
 * never write a message into a log line.
 */
public final class RequestMessages {

	private static final String EXAMINE_THE_REQUEST = "Examine the request in the invoker.";

	private static final String EXAMINE_THE_REQUEST_OF_THE_NODE = "Examine the request in the workflow.";

	private static final String EXAMINE_THE_NETWORK = "Examine the host name and the network.";

	private static final String ITS_HOST = "its host";

	private static final int MAX_NAMED_PARTS = 5;

	/** A stored result keeps the message, and a name in an invoker has no length limit of its own. */
	private static final int MAX_MESSAGE_CHARS = 2000;

	private static final String CUT_MARK = "...";

	private RequestMessages() {
	}

	public static String of(SentRequest request, int timeoutSeconds) {
		if (request.kept() || request.reason() == null) {
			return null;
		}
		return ofAFailed(request, request.facts(), timeoutSeconds);
	}

	/**
	 * Never names the host: a value of the connector gives it, and an OpenCelium user who reads the run possibly has no
	 * access to the connector.
	 */
	public static String ofStepOfANode(SentRequest step, int timeoutSeconds) {
		return ofAFailed(step, new RequestFacts(null, step.facts().items(), step.facts().paths()), timeoutSeconds);
	}

	private static String ofAFailed(SentRequest request, RequestFacts facts, int timeoutSeconds) {
		return cut(causeOf(request.reason(), nameOf(request), request.statusCode(), facts, timeoutSeconds) + " "
				+ adviceOf(request.reason(), examineValues(request.reason(), facts), EXAMINE_THE_REQUEST));
	}

	/** Never names the host, because a value of the run can give it. */
	public static String ofRequestNode(String alias, RequestOutcome.Reason reason, Integer statusCode,
			int timeoutSeconds) {
		String advice = switch (reason) {
			case STATUS_CODE, TOO_LARGE -> EXAMINE_THE_REQUEST_OF_THE_NODE;
			case NO_CONNECTION -> EXAMINE_THE_NETWORK;
			case TLS -> "Examine the TLS certificate of the host.";
			case TIMEOUT -> "Examine the host.";
			case PROXY -> "Examine the global proxy.";
			case INCORRECT_VALUE, ERROR_CONDITION, NO_VALUE ->
				throw new IllegalArgumentException("A failed request of a request node cannot have this reason.");
		};
		return cut(causeOf(reason, ofTheNode(alias), statusCode, RequestFacts.NONE, timeoutSeconds) + " " + advice);
	}

	/** Never names the host, for the reasons of {@link #ofStepOfANode} and {@link #ofRequestNode}. */
	public static String ofOperationNode(String alias, RequestOutcome.Reason reason, Integer statusCode,
			List<String> items, List<String> paths, int timeoutSeconds) {
		RequestFacts facts = new RequestFacts(null, items, paths);
		String examineItems = items.isEmpty() ? EXAMINE_THE_REQUEST_OF_THE_NODE
				: "Examine the request in the workflow and the values of " + joined(items, "and") + ".";
		return cut(causeOf(reason, ofTheNode(alias), statusCode, facts, timeoutSeconds) + " "
				+ adviceOf(reason, examineItems, EXAMINE_THE_REQUEST_OF_THE_NODE));
	}

	/** Never names the host, for the reason of {@link #ofStepOfANode}. */
	public static String ofARefusedStepOfANode(SentRequest step) {
		return ofTooManyRequests(nameOf(step), step.statusCode());
	}

	/** Never names the host, for the reason of {@link #ofRequestNode}. */
	public static String ofARefusedOperationNode(String alias, Integer statusCode) {
		return ofTooManyRequests(ofTheNode(alias), statusCode);
	}

	private static String ofTooManyRequests(String name, Integer statusCode) {
		return cut("The request " + name + " got the status code " + statusCode
				+ ", because the external system gets too many requests. Examine the field limits of the connector.");
	}

	/** Names no connector, because a request node has none. */
	public static String ofTimeLimitOfANode(String alias, int timeoutSeconds) {
		return cut(causeOf(RequestOutcome.Reason.TIMEOUT, ofTheNode(alias), null, RequestFacts.NONE, timeoutSeconds)
				+ " Examine the host and the field timeoutSeconds of the node.");
	}

	/** The number stays in the text, also when the message is too long. */
	public static String withTheTries(String message, int tries) {
		String ofTheTries = " The request had " + tries + " tries.";
		return cut(message, MAX_MESSAGE_CHARS - ofTheTries.length()) + ofTheTries;
	}

	/** For a request that was open when the process ended, and that is not safe to send again. */
	public static String ofALostRequest(String alias, int tries) {
		String message = cut("The process of OpenCelium ended while a request " + ofTheNode(alias)
				+ " was open. The external system possibly did the work. Examine the external system before you start the"
				+ " workflow again.");
		return tries > 1 ? withTheTries(message, tries) : message;
	}

	public static String ofUnreadableResponse(String alias) {
		return cut("The error conditions cannot read the response to the request " + ofTheNode(alias)
				+ ", because it is above a limit. Examine the request in the workflow and the error conditions in the"
				+ " invoker.");
	}

	public static String ofPageAboveALimit(String alias) {
		return ofUnreadablePage(alias, "it is above a limit.");
	}

	public static String ofPageWithoutJson(String alias) {
		return ofUnreadablePage(alias, "it is not JSON. A list in pages must be JSON.");
	}

	private static String ofUnreadablePage(String alias, String cause) {
		return cut("The pagination cannot read the response to the request " + ofTheNode(alias) + ", because " + cause
				+ " Examine the request in the workflow and the pagination in the invoker.");
	}

	public static String ofTooManyPages(String alias, int maxPages) {
		return cut("The list " + ofTheNode(alias) + " has more pages than the limit " + maxPages
				+ ". Use larger pages in the workflow, or a higher value for the setting runs.max-pages.");
	}

	/** Also for an empty list whose body is too large without an element. */
	public static String ofATooLargeElement(String alias, int maxBytes) {
		return cut("The body of a request " + ofTheNode(alias) + " would be larger than the limit maxBytes " + maxBytes
				+ " of its split, even with no more than 1 element of the list, so the request was not sent. Use a higher"
				+ " maxBytes, or smaller values in the workflow.");
	}

	public static String ofARepeatedPage(String alias) {
		return ofTheNextValue(alias, "gives a next value that a request already used, so its pages would repeat.");
	}

	public static String ofAnotherNextAddress(String alias) {
		return ofTheNextValue(alias, "gives a next URL with another address than the first request.");
	}

	public static String ofAnIncorrectNextValue(String alias) {
		return ofTheNextValue(alias, "gives a next value that a request cannot have.");
	}

	private static String ofTheNextValue(String alias, String cause) {
		return cut("The list " + ofTheNode(alias) + " " + cause
				+ " Examine the request in the workflow and the pagination in the invoker.");
	}

	private static String ofTheNode(String alias) {
		return "of the node " + alias;
	}

	private static String causeOf(RequestOutcome.Reason reason, String name, Integer statusCode, RequestFacts facts,
			int timeoutSeconds) {
		return switch (reason) {
			case INCORRECT_VALUE -> "The request " + name + " was not sent, because a value has a character that a header"
					+ " cannot have, or is above a limit.";
			case STATUS_CODE -> "The request " + name + " got the status code " + statusCode + ".";
			case ERROR_CONDITION -> "An error condition of the request " + name + " applies" + atPaths(facts) + ".";
			case NO_VALUE -> "The response to the request " + name + " has no value" + atPaths(facts) + ".";
			case NO_CONNECTION -> "The request " + name + " cannot connect to " + hostOf(facts) + ".";
			case TLS -> "The TLS connection of the request " + name + " to " + hostOf(facts) + " failed.";
			case TIMEOUT -> "The request " + name + " got no full response from " + hostOf(facts) + " in "
					+ timeoutSeconds + " seconds.";
			case TOO_LARGE -> "The response body of the request " + name + " is larger than the size limit.";
			case PROXY -> "The request " + name + " cannot go through the proxy.";
		};
	}

	private static String adviceOf(RequestOutcome.Reason reason, String examineItems, String examineRequest) {
		return switch (reason) {
			case INCORRECT_VALUE, STATUS_CODE, ERROR_CONDITION, NO_VALUE -> examineItems;
			case NO_CONNECTION -> EXAMINE_THE_NETWORK;
			case TLS -> "Examine the TLS certificate of the host and the TLS certificate check of the connector.";
			case TIMEOUT -> "Examine the host and the time limit of the connector.";
			case TOO_LARGE -> examineRequest;
			case PROXY -> "Examine the proxy of the connector.";
		};
	}

	private static String cut(String message) {
		return cut(message, MAX_MESSAGE_CHARS);
	}

	private static String cut(String message, int maxChars) {
		if (message.length() <= maxChars) {
			return message;
		}
		int end = maxChars - CUT_MARK.length();
		if (Character.isHighSurrogate(message.charAt(end - 1))) {
			end--;
		}
		return message.substring(0, end) + CUT_MARK;
	}

	private static String nameOf(SentRequest request) {
		String name = request.name();
		return name == null || name.isBlank() ? request.operationId() : "\"" + name + "\"";
	}

	private static String hostOf(RequestFacts facts) {
		return facts.host() == null ? ITS_HOST : "the host " + facts.host();
	}

	private static String atPaths(RequestFacts facts) {
		return facts.paths().isEmpty() ? "" : " at " + joined(facts.paths(), "or");
	}

	private static String examineValues(RequestOutcome.Reason reason, RequestFacts facts) {
		List<String> values = new ArrayList<>();
		if (!facts.items().isEmpty()) {
			values.add("the values of " + joined(facts.items(), "and"));
		}
		if (reason == RequestOutcome.Reason.INCORRECT_VALUE && !facts.paths().isEmpty()) {
			values.add("the values that the authentication steps give at " + joined(facts.paths(), "and"));
		}
		return values.isEmpty() ? EXAMINE_THE_REQUEST : "Examine " + String.join(", and ", values) + ".";
	}

	private static String joined(List<String> parts, String lastJoiner) {
		if (parts.size() > MAX_NAMED_PARTS) {
			return String.join(", ", parts.subList(0, MAX_NAMED_PARTS)) + " " + lastJoiner + " "
					+ (parts.size() - MAX_NAMED_PARTS) + " more";
		}
		if (parts.size() == 1) {
			return parts.get(0);
		}
		return String.join(", ", parts.subList(0, parts.size() - 1)) + " " + lastJoiner + " " + parts.getLast();
	}

}
