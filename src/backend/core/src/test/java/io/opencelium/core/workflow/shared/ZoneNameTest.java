package io.opencelium.core.workflow.shared;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A zone name is a name of the IANA time zone database that the installed Java knows. An offset is no zone name in each
 * of its forms, because it does not know the summer time. Java can read more texts as a time zone than the zone names:
 * the offsets, and the names that start with {@code SystemV/}, which the IANA database does not have.
 */
class ZoneNameTest {

	/** The name {@code Etc/GMT+1} has the characters of an offset, but the IANA database has it as a name. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "Europe/Berlin", "Asia/Tashkent", "America/Argentina/Buenos_Aires", "UTC", "GMT",
			"Etc/UTC", "Etc/GMT+1" })
	void isZoneNameGivesTrueWhenTheIanaDatabaseAndTheInstalledJavaHaveTheName(String text) {
		assertThat(ZoneName.isZoneName(text)).isTrue();
	}

	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "+02:00", "+02", "-05:30", "Z", "GMT+2", "GMT+01:00", "UTC+02:00", "UT+1" })
	void isZoneNameGivesFalseWhenTheTextIsAnOffset(String text) {
		assertThat(ZoneName.isZoneName(text)).isFalse();
	}

	/** The installed Java has the first 2 names, and it does not have the last one. */
	@ParameterizedTest(name = "{0}")
	@ValueSource(strings = { "SystemV/PST8PDT", "SystemV/EST5", "EST" })
	void isZoneNameGivesFalseWhenTheIanaDatabaseOrTheInstalledJavaDoesNotHaveTheOldName(String text) {
		assertThat(ZoneName.isZoneName(text)).isFalse();
	}

	@ParameterizedTest(name = "\"{0}\"")
	@ValueSource(strings = { "", " ", " Europe/Berlin", "Europe/Berlin ", "europe/berlin", "Europe", "Mars/Phobos",
			"CET-1CEST,M3.5.0,M10.5.0/3" })
	void isZoneNameGivesFalseWhenTheTextIsNoTimeZone(String text) {
		assertThat(ZoneName.isZoneName(text)).isFalse();
	}

}
