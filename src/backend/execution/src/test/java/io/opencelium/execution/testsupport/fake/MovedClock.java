package io.opencelium.execution.testsupport.fake;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A UTC clock that stands still until a test moves it. */
public final class MovedClock extends Clock {

	private volatile Instant now;

	public MovedClock(Instant start) {
		this.now = start;
	}

	public void moveTo(Instant instant) {
		now = instant;
	}

	@Override
	public Instant instant() {
		return now;
	}

	@Override
	public ZoneId getZone() {
		return ZoneOffset.UTC;
	}

	@Override
	public Clock withZone(ZoneId zone) {
		throw new UnsupportedOperationException("MovedClock is UTC only");
	}

}
