package io.opencelium.execution.request;

/**
 * {@code readResponseBytes} limits only a body that an error condition, a refusal rule or a value path reads.
 * {@link RequestClient#sendForFullResponse} does not use it.
 */
public record HeldSizes(long requestBytes, long readResponseBytes, long valueCharacters) {

	public static final HeldSizes OF_A_RUN = new HeldSizes(Long.MAX_VALUE, Long.MAX_VALUE, RequestLimits.MAX_CHARACTERS);

}
