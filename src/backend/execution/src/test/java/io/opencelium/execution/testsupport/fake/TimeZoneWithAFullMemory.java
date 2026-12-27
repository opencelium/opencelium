package io.opencelium.execution.testsupport.fake;

import java.time.zone.ZoneRules;
import java.time.zone.ZoneRulesProvider;
import java.util.NavigableMap;
import java.util.Set;

/**
 * A time zone that the JVM knows, but whose rules it cannot read: each read gives an {@link OutOfMemoryError}, as when the
 * memory of the process is full at this moment. The JVM does not forget a time zone, so this one stays until the end of the
 * process. Its name belongs to no real time zone, so no other test reads it.
 */
public final class TimeZoneWithAFullMemory extends ZoneRulesProvider {

	private static final String NAME = "Test/Full_Memory";

	static {
		registerProvider(new TimeZoneWithAFullMemory());
	}

	private TimeZoneWithAFullMemory() {
	}

	/** Gives the time zone to the JVM, 1 time for all calls. Returns its name, for the settings of a workflow. */
	public static String register() {
		return NAME;
	}

	@Override
	protected Set<String> provideZoneIds() {
		return Set.of(NAME);
	}

	@Override
	protected ZoneRules provideRules(String zoneId, boolean forCaching) {
		throw new OutOfMemoryError("No memory for the rules of the time zone.");
	}

	@Override
	protected NavigableMap<String, ZoneRules> provideVersions(String zoneId) {
		throw new OutOfMemoryError("No memory for the rules of the time zone.");
	}

}
