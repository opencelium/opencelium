package io.opencelium.execution.request;

/**
 * The most that 1 request of an invoker, its response and the values of its items can hold in the memory while the request
 * waits for the external system.
 *
 * @param requestBytes      the largest request in bytes: the URL, the name and the value of each header, and the body in
 *                          UTF-8, also with the fixed text of the invoker. Each header counts 400 bytes besides its
 *                          name and its value.
 * @param readResponseBytes the largest response body in bytes that an error condition or a value path reads. The client
 *                          keeps no byte of another body, so this limit does not apply to it.
 * @param valueCharacters   the most characters that the values of the placeholders of 1 request have together, as
 *                          {@link ItemValues} counts them. The values of all step items, the kept and the new ones, have
 *                          the same limit in a count of their own.
 */
public record HeldSizes(long requestBytes, long readResponseBytes, long valueCharacters) {

	/**
	 * The sizes of a run. The request has only the limit of its values, and the response body has only the limit of
	 * {@link RequestLimits#maxResponseBodyBytes()}.
	 */
	public static final HeldSizes OF_A_RUN = new HeldSizes(Long.MAX_VALUE, Long.MAX_VALUE, RequestLimits.MAX_CHARACTERS);

}
