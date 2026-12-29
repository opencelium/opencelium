package io.opencelium.core.workflow.shared;

import java.time.ZoneId;

public final class ZoneName {

	private static final String ONLY_IN_JAVA = "SystemV/";

	private ZoneName() {
	}

	/** Not {@code ZoneId.of}: it also accepts an offset, which does not know the summer time. */
	public static boolean isZoneName(String text) {
		return ZoneId.getAvailableZoneIds().contains(text) && !text.startsWith(ONLY_IN_JAVA);
	}

}
