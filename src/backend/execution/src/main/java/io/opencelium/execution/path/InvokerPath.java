package io.opencelium.execution.path;

/**
 * A path into a response in the dialect of the invoker format: {@code body.$} or {@code header.$}, followed by a
 * JSONPath of the Jayway dialect without the text {@code =~}, also in a quoted value, and with 500 characters or less
 * in all. The filter {@code =~} is refused because it runs a regular expression of the file without a time limit, and
 * the limit of the length keeps the reader of the path from a stack overflow. The constructor refuses a path outside
 * the dialect, and the refusal holds no part of the path text, because a path comes from an uploaded file.
 *
 * @param source   the part of the response that the path reads
 * @param jsonPath the JSONPath after the prefix, from its {@code $}
 */
public record InvokerPath(PathSource source, String jsonPath) {

	/**
	 * @param text the text of a path, for example {@code body.$.items[0].id}
	 * @return the path
	 * @throws IllegalArgumentException when the text is outside the dialect; the message holds no part of the text
	 */
	public static InvokerPath parse(String text) {
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
