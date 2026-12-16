package io.opencelium.execution.path;

import java.util.List;

import io.opencelium.common.invoker.Response;

/**
 * The evaluation of a path of the invoker format against a received response, and of the error conditions of the
 * responses of an operation.
 * <p>
 * A path {@code body.$} reads the body only when the header {@code Content-Type} names a JSON media type and the body
 * is JSON of a limited nesting depth; for each other body it finds no value. A path {@code header.$} reads the headers
 * with names that are not case-sensitive, and {@code header.$.cookies} reads the cookies of the headers
 * {@code Set-Cookie}.
 */
public final class ResponsePath {

	private ResponsePath() {
	}

	/**
	 * @param path     the path
	 * @param response the received response
	 * @return the text of each value that the path finds, without the nulls; empty when it finds none
	 */
	public static List<String> values(InvokerPath path, ReceivedResponse response) {
		throw new UnsupportedOperationException();
	}

	/**
	 * The response of the operation that applies is the one with the exact status code, else the one with the range of
	 * its class, for example {@code 2XX}, else {@code default}. When the body is not a JSON body, no error condition with
	 * a path {@code body.$} applies, also not one with {@code exists="false"}; a path {@code header.$} and a
	 * {@code contains} without a path still apply.
	 *
	 * @param responses the responses of the operation, each with its error conditions
	 * @param response  the received response
	 * @return {@code true} when at least 1 error condition of the response of the operation that applies to the status
	 *         code applies; {@code false} when no response of the operation applies
	 */
	public static boolean errorConditionApplies(List<Response> responses, ReceivedResponse response) {
		throw new UnsupportedOperationException();
	}

}
