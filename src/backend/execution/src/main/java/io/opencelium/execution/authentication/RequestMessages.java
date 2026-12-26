package io.opencelium.execution.authentication;

import java.util.ArrayList;
import java.util.List;

import io.opencelium.execution.request.RequestOutcome;

/**
 * The fixed message of each reason of a failed request of the run of the authentication steps, in English. A message
 * tells the OpenCelium user what to examine, and it names only the name of the request or its ID, the status code, the
 * time limit of the connector, the paths of the step references or of the error conditions, and the names of the items
 * that the request uses. Only a message of a connector test also names the host of the request. A message holds no value,
 * no header and no body.
 * <p>
 * The messages are here and not in core, because a worker has no core. Thus the same failed request has the same
 * message in each application.
 * <p>
 * The request is named by its name in double quotes, else by its ID: the step ID of an authentication step, or the ID
 * of the operation. A reason that a value of an item can cause ends with the items that the request uses, or with the
 * advice to examine the request in the invoker when it uses none. The message of a request that a value makes incorrect
 * also names the paths of the step references that the request uses, because the value can come from the response to an
 * authentication step. A reason that no value can cause, for example a
 * connection that fails, names no item. A part that the facts of the request do not give is left out, so no message has
 * an empty part. A message names at most 5 items and 5 paths, and then the number of the others, and it has at most
 * 2000 characters, cut at the end with {@code ...}, so that a stored result stays small also for an invoker with many
 * items or error conditions, or with a long name, host or item name.
 */
public final class RequestMessages {

	private static final String EXAMINE_THE_REQUEST = "Examine the request in the invoker.";

	private static final String EXAMINE_THE_REQUEST_OF_THE_NODE = "Examine the request in the workflow.";

	private static final String EXAMINE_THE_NETWORK = "Examine the host name and the network.";

	private static final String ITS_HOST = "its host";

	/** The largest number of items, and of paths, that a message names. */
	private static final int MAX_NAMED_PARTS = 5;

	/**
	 * The largest length of a message: a stored result keeps it, and a name, a host or an item name of an invoker has
	 * no length limit of its own.
	 */
	private static final int MAX_MESSAGE_CHARS = 2000;

	/** The end of a message that was cut. */
	private static final String CUT_MARK = "...";

	private RequestMessages() {
	}

	/**
	 * @param request        a request of the run, with the facts that the message can name
	 * @param timeoutSeconds the time limit of the connector in seconds
	 * @return the message of the reason of the request; {@code null} for a successful request and for a kept step
	 */
	public static String of(SentRequest request, int timeoutSeconds) {
		if (request.kept() || request.reason() == null) {
			return null;
		}
		return ofAFailed(request, request.facts(), timeoutSeconds);
	}

	/**
	 * The message for a failed authentication step of an {@code operation} node. It is the one of {@link #of}, but it never
	 * names the host: a value of the connector gives the host, and an OpenCelium user who reads the run possibly has no
	 * access to the connector.
	 *
	 * @param step           the failed authentication step
	 * @param timeoutSeconds the time limit of the connector in seconds
	 * @return the message of the reason of the step
	 */
	public static String ofStepOfANode(SentRequest step, int timeoutSeconds) {
		return ofAFailed(step, new RequestFacts(null, step.facts().items(), step.facts().paths()), timeoutSeconds);
	}

	/** @param facts the facts that the message can name */
	private static String ofAFailed(SentRequest request, RequestFacts facts, int timeoutSeconds) {
		return cut(causeOf(request.reason(), nameOf(request), request.statusCode(), facts, timeoutSeconds) + " "
				+ adviceOf(request.reason(), examineValues(request.reason(), facts), EXAMINE_THE_REQUEST));
	}

	/**
	 * The message for a {@code request} node, which has no connector and no invoker. It names only the alias of the node,
	 * the status code and the time limit. It never names the host, because a value of the run can give the host.
	 *
	 * @param alias          the alias of the node
	 * @param reason         the reason of the failed request
	 * @param statusCode     the status code of the response; {@code null} when the status line did not come
	 * @param timeoutSeconds the time limit of the request in seconds
	 * @return the message of the reason
	 * @throws IllegalArgumentException for the reasons {@code ERROR_CONDITION} and {@code NO_VALUE}: a {@code request}
	 *                                  node has no error condition and no value path; and for {@code INCORRECT_VALUE}: a
	 *                                  value that makes its request incorrect is an error of a field of the node
	 */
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

	/**
	 * The message for the request of an {@code operation} node. It names only the alias of the node, the status code, the
	 * time limit, the items and the paths. It never names the host, because a value of the workflow can give the host.
	 *
	 * @param alias          the alias of the node
	 * @param reason         the reason of the failed request
	 * @param statusCode     the status code of the response; {@code null} when the status line did not come
	 * @param items          the name of each public and protected item that the request needs, in the order of first use
	 * @param paths          the path of each error condition for the status code, for the reason {@code ERROR_CONDITION}
	 * @param timeoutSeconds the time limit of the connector in seconds
	 * @return the message of the reason
	 */
	public static String ofOperationNode(String alias, RequestOutcome.Reason reason, Integer statusCode,
			List<String> items, List<String> paths, int timeoutSeconds) {
		RequestFacts facts = new RequestFacts(null, items, paths);
		String examineItems = items.isEmpty() ? EXAMINE_THE_REQUEST_OF_THE_NODE
				: "Examine the request in the workflow and the values of " + joined(items, "and") + ".";
		return cut(causeOf(reason, ofTheNode(alias), statusCode, facts, timeoutSeconds) + " "
				+ adviceOf(reason, examineItems, EXAMINE_THE_REQUEST_OF_THE_NODE));
	}

	/**
	 * The message for an {@code operation} node whose error conditions cannot read the response in the limits of the run.
	 *
	 * @param alias the alias of the node
	 */
	public static String ofUnreadableResponse(String alias) {
		return cut("The error conditions cannot read the response to the request " + ofTheNode(alias)
				+ ", because it is above a limit. Examine the request in the workflow and the error conditions in the"
				+ " invoker.");
	}

	/**
	 * The message for an {@code operation} node whose pagination cannot read a page in the limits of the run.
	 *
	 * @param alias the alias of the node
	 */
	public static String ofPageAboveALimit(String alias) {
		return ofUnreadablePage(alias, "it is above a limit.");
	}

	/**
	 * The message for an {@code operation} node whose pagination got a page that is no JSON.
	 *
	 * @param alias the alias of the node
	 */
	public static String ofPageWithoutJson(String alias) {
		return ofUnreadablePage(alias, "it is not JSON. A list in pages must be JSON.");
	}

	private static String ofUnreadablePage(String alias, String cause) {
		return cut("The pagination cannot read the response to the request " + ofTheNode(alias) + ", because " + cause
				+ " Examine the request in the workflow and the pagination in the invoker.");
	}

	/**
	 * The message for an {@code operation} node whose list has a next page after the last page that the run permits.
	 *
	 * @param alias    the alias of the node
	 * @param maxPages the limit of the run for the pages of 1 list
	 */
	public static String ofTooManyPages(String alias, int maxPages) {
		return cut("The list " + ofTheNode(alias) + " has more pages than the limit " + maxPages
				+ ". Use larger pages in the workflow, or a higher value for the setting runs.max-pages.");
	}

	/**
	 * The message for an {@code operation} node whose list gives a cursor or a next URL that a request of the list already
	 * had.
	 *
	 * @param alias the alias of the node
	 */
	public static String ofARepeatedPage(String alias) {
		return ofTheNextValue(alias, "gives a next value that a request already used, so its pages would repeat.");
	}

	/**
	 * The message for an {@code operation} node whose list gives a next URL that does not go to the address of the first
	 * request.
	 *
	 * @param alias the alias of the node
	 */
	public static String ofAnotherNextAddress(String alias) {
		return ofTheNextValue(alias, "gives a next URL with another address than the first request.");
	}

	/**
	 * The message for an {@code operation} node whose list gives a cursor that its place in the request does not accept, or
	 * a cursor or a next URL that is too long.
	 *
	 * @param alias the alias of the node
	 */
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

	/**
	 * What occurred. The sentence is the same for a connector test, a {@code request} node and an {@code operation} node.
	 *
	 * @param name the name of the request, as the sentence has it after "the request"
	 */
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

	/**
	 * What the OpenCelium user can examine for a request of a connector.
	 *
	 * @param examineItems   the advice for a reason that a value of an item can cause
	 * @param examineRequest the advice for a response that is too large
	 */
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

	/**
	 * The message as it is when it has at most {@value #MAX_MESSAGE_CHARS} characters; else its start and {@code ...},
	 * with at most {@value #MAX_MESSAGE_CHARS} characters in all. The cut never falls inside a character of 2 chars, so
	 * the message holds no half of a character.
	 */
	private static String cut(String message) {
		if (message.length() <= MAX_MESSAGE_CHARS) {
			return message;
		}
		int end = MAX_MESSAGE_CHARS - CUT_MARK.length();
		if (Character.isHighSurrogate(message.charAt(end - 1))) {
			end--;
		}
		return message.substring(0, end) + CUT_MARK;
	}

	/** The name in double quotes; for a request without a name, the ID of the step or of the operation. */
	private static String nameOf(SentRequest request) {
		String name = request.name();
		return name == null || name.isBlank() ? request.operationId() : "\"" + name + "\"";
	}

	private static String hostOf(RequestFacts facts) {
		return facts.host() == null ? ITS_HOST : "the host " + facts.host();
	}

	/** The paths after a space and {@code at}; nothing for a request without a path. */
	private static String atPaths(RequestFacts facts) {
		return facts.paths().isEmpty() ? "" : " at " + joined(facts.paths(), "or");
	}

	/**
	 * The advice with the items that the request uses, and for an incorrect value also with the paths of the step
	 * references that it uses; the advice to examine the request when it uses none.
	 */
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

	/**
	 * The parts as {@code a}, {@code a and b} or {@code a, b and c}, with the last word of the call as the joiner. Above
	 * {@value #MAX_NAMED_PARTS} parts, the first ones and the number of the others, as {@code a, b, c, d, e and 2 more}:
	 * a stored result keeps the message, and an invoker can have many items and error conditions.
	 */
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
