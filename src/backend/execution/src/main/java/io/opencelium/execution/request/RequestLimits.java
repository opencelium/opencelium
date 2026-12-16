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

}
