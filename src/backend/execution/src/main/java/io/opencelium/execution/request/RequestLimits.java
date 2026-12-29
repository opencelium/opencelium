package io.opencelium.execution.request;

import java.time.Duration;

public record RequestLimits(Duration timeout, boolean tlsCertificateCheck, long maxResponseBodyBytes, HeldSizes held) {

	public static final long MAX_CHARACTERS = 10_485_760;

	public static final long MAX_STEP_RESPONSE_BYTES = 10L * 1024 * 1024;

	public RequestLimits(Duration timeout, boolean tlsCertificateCheck, long maxResponseBodyBytes) {
		this(timeout, tlsCertificateCheck, maxResponseBodyBytes, HeldSizes.OF_A_RUN);
	}

}
