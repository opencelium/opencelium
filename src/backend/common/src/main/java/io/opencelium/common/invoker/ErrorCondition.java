package io.opencelium.common.invoker;

/**
 * An error condition of a response: when it holds, the response is an error.
 *
 * @param path     the path in the response, {@code body.$} or {@code header.$} and a JSONPath; the text of the
 *                 record shows no content of it, because a filter can hold a credential
 * @param exists   {@code true} when the path must have a value, {@code false} when it must have none
 * @param equals   the text that the value at the path must equal; the text of the record shows no content of it
 * @param contains the text that the value at the path, or the full body, must contain; the text of the record shows
 *                 no content of it
 */
public record ErrorCondition(String path, Boolean exists, String equals, String contains) {

	@Override
	public String toString() {
		return "ErrorCondition[path=" + ModelSupport.masked(path) + ", exists=" + exists + ", equals="
				+ ModelSupport.masked(equals) + ", contains=" + ModelSupport.masked(contains) + "]";
	}

}
