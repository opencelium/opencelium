package io.opencelium.execution.request;

import java.time.Duration;

/**
 * The limits of 1 request.
 *
 * @param timeout              the time limit of the request and its full response
 * @param tlsCertificateCheck  {@code false} accepts each TLS certificate
 * @param maxResponseBodyBytes the largest response body that the request reads, in bytes
 */
public record RequestLimits(Duration timeout, boolean tlsCertificateCheck, long maxResponseBodyBytes) {

	/**
	 * The most characters that the values of 1 request give in total: 10 MiB of characters. For a request of a connector,
	 * these are the values of the placeholders and the copies of the path parameter values. For a node, these are the
	 * parameters, the headers and the fields of a form. The values of its placeholders have the same limit in a count of
	 * their own.
	 */
	public static final long MAX_CHARACTERS = 10_485_760;

}
