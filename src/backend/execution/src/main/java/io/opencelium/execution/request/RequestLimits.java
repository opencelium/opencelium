package io.opencelium.execution.request;

import java.time.Duration;

/**
 * The limits of 1 request.
 *
 * @param timeout              the time limit of the request and its full response
 * @param tlsCertificateCheck  {@code false} accepts each TLS certificate
 * @param maxResponseBodyBytes the largest response body that the request reads, in bytes
 * @param held                 the sizes that the request can hold in the memory
 */
public record RequestLimits(Duration timeout, boolean tlsCertificateCheck, long maxResponseBodyBytes, HeldSizes held) {

	/**
	 * The most characters that the values of 1 request give in total: 10 MiB of characters. A connector test has a
	 * smaller number ({@link HeldSizes#valueCharacters()}). For a request of a connector, these are the values of the
	 * placeholders and the copies of the path parameter values. For a node, these are the parameters, the headers and
	 * the fields of a form. The values of its placeholders have the same limit in a count of their own.
	 */
	public static final long MAX_CHARACTERS = 10_485_760;

	/**
	 * The largest response body of an authentication step in bytes: 10 MB. A connector test has the same limit for each of
	 * its requests. It has a smaller one for a body that it reads ({@link HeldSizes#readResponseBytes()}).
	 */
	public static final long MAX_STEP_RESPONSE_BYTES = 10L * 1024 * 1024;

	/** The limits of a request of a run, with {@link HeldSizes#OF_A_RUN}. */
	public RequestLimits(Duration timeout, boolean tlsCertificateCheck, long maxResponseBodyBytes) {
		this(timeout, tlsCertificateCheck, maxResponseBodyBytes, HeldSizes.OF_A_RUN);
	}

}
