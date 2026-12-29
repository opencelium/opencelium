package io.opencelium.execution.request;

/**
 * The most that 1 request of an invoker, its response and the values of its items can hold in the memory while the request
 * waits for the external system.
 */
public record HeldSizes(long requestBytes, long readResponseBytes, long valueCharacters) {

	/**
	 * The sizes of a run. The request has only the limit of its values, and the response body has only the limit of
	 * {@link RequestLimits#maxResponseBodyBytes()}.
	 */
	public static final HeldSizes OF_A_RUN = new HeldSizes(Long.MAX_VALUE, Long.MAX_VALUE, RequestLimits.MAX_CHARACTERS);

}
