package io.opencelium.core.workflow.shared;

/**
 * {@code timeZone} is possibly no {@link ZoneName}: the time zone of the host of core can be only an offset, and a
 * stored zone name can be unknown after a change to another Java.
 */
public record AppliedSettings(String timeZone, long maxDurationSeconds, SecondStart secondStart, FullLog fullLog) {

	public record FullLog(boolean enabled, int keepSuccessful, int keepFailed) {

	}

}
