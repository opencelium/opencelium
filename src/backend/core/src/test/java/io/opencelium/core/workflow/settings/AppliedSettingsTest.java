package io.opencelium.core.workflow.settings;

import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import io.opencelium.common.secret.SecretReference;
import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.AppliedSettings;
import io.opencelium.core.workflow.shared.SecondStart;
import io.opencelium.core.workflow.shared.WorkflowSettings;

import static io.opencelium.core.workflow.shared.SecondStart.PARALLEL;
import static io.opencelium.core.workflow.shared.SecondStart.WAIT;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The applied settings of a workflow, which its next run uses: for each setting the choice of the OpenCelium user, the
 * admin limit or the default.
 * <ul>
 * <li>The time zone is the choice, then the time zone of the tenant, then the time zone of the host of core. The last
 * one can be only an offset. A stored zone name that the installed Java does not know stays as it is.</li>
 * <li>The longest run time is the choice, or the admin limit without a choice. 1 hour of the limit is 3,600
 * seconds.</li>
 * <li>The second start is 1 value, which applies to each kind of start. It is the choice, or {@code parallel} without a
 * choice.</li>
 * <li>A run keeps the data of its run log for the days of the choice, or for 7 days without a choice.</li>
 * </ul>
 * An admin limit applies to a choice and to a default above it. The host of each test has the time zone
 * {@code Asia/Kathmandu}, when the test names no other one.
 */
class AppliedSettingsTest {

	private static final ZoneId HOST = ZoneId.of("Asia/Kathmandu");

	/** The admin settings of a new installation: no time zone of the tenant, 24 hours and 30 days. */
	private static final AdminSettings NEW_INSTALLATION = new AdminSettings(null, 24, 30);

	private final AppliedSettingsService service = new AppliedSettingsService(new StoredAdminSettings(Map.of()), HOST);

	@Test
	void appliedGivesEachDefaultWhenTheWorkflowHasNoChoiceAndTheInstallationIsNew() {
		AppliedSettings applied = service.applied(WorkflowSettings.NO_CHOICE, NEW_INSTALLATION);

		assertThat(applied)
			.extracting(AppliedSettings::timeZone, AppliedSettings::maxDurationSeconds, AppliedSettings::secondStart,
					AppliedSettings::keepLogDataDays)
			.containsExactly("Asia/Kathmandu", 86_400L, PARALLEL, 7);
	}

	@Test
	void appliedGivesEachChoiceWhenTheWorkflowHasEachSettingInsideTheLimits() {
		WorkflowSettings choices = new WorkflowSettings("Europe/Berlin", 600L, WAIT, 14);

		AppliedSettings applied = service.applied(choices, new AdminSettings("Asia/Tashkent", 24, 30));

		assertThat(applied)
			.extracting(AppliedSettings::timeZone, AppliedSettings::maxDurationSeconds, AppliedSettings::secondStart,
					AppliedSettings::keepLogDataDays)
			.containsExactly("Europe/Berlin", 600L, WAIT, 14);
	}

	@Test
	void appliedGivesTheTimeZoneOfTheTenantWhenTheWorkflowHasNoTimeZone() {
		AppliedSettings applied = service.applied(WorkflowSettings.NO_CHOICE,
				new AdminSettings("Asia/Tashkent", 24, 30));

		assertThat(applied.timeZone()).isEqualTo("Asia/Tashkent");
	}

	@ParameterizedTest
	@ValueSource(strings = { "GMT+01:00", "GMT-05:00" })
	void appliedGivesTheOffsetOfTheHostWhenTheHostHasNoZoneName(String offset) {
		AppliedSettingsService onAHostWithAnOffset = new AppliedSettingsService(new StoredAdminSettings(Map.of()),
				ZoneId.of(offset));

		AppliedSettings applied = onAHostWithAnOffset.applied(WorkflowSettings.NO_CHOICE, NEW_INSTALLATION);

		assertThat(applied.timeZone()).isEqualTo(offset);
	}

	/** Core accepted the zone name in the past, and then another Java came, which does not have the name. */
	@Test
	void appliedGivesTheStoredTimeZoneWhenTheInstalledJavaDoesNotKnowIt() {
		AppliedSettings ofTheWorkflow = service.applied(withTimeZone("Mars/Phobos"), NEW_INSTALLATION);
		AppliedSettings ofTheTenant = service.applied(WorkflowSettings.NO_CHOICE,
				new AdminSettings("Mars/Deimos", 24, 30));

		assertThat(ofTheWorkflow.timeZone()).as("the choice of the workflow").isEqualTo("Mars/Phobos");
		assertThat(ofTheTenant.timeZone()).as("the time zone of the tenant").isEqualTo("Mars/Deimos");
	}

	/** The largest limit is 2,147,483,647 hours, and its seconds need 64 bits. */
	@ParameterizedTest(name = "a limit of {0} hours")
	@CsvSource({ "24, 86400", "1, 3600", "1000, 3600000", "600000, 2160000000", "2147483647, 7730941129200" })
	void appliedGivesTheLimitInSecondsWhenTheWorkflowHasNoLongestRunTime(int maxDurationHours, long expected) {
		AppliedSettings applied = service.applied(WorkflowSettings.NO_CHOICE,
				new AdminSettings(null, maxDurationHours, 30));

		assertThat(applied.maxDurationSeconds()).isEqualTo(expected);
	}

	@ParameterizedTest(name = "{1} seconds with a limit of {0} hours")
	@CsvSource({ "24, 1, 1", "1, 3599, 3599", "1, 3600, 3600", "2147483647, 7730941129200, 7730941129200" })
	void appliedGivesTheLongestRunTimeOfTheWorkflowWhenItIsNotAboveTheLimit(int maxDurationHours, long choice,
			long expected) {
		AppliedSettings applied = service.applied(withMaxDuration(choice),
				new AdminSettings(null, maxDurationHours, 30));

		assertThat(applied.maxDurationSeconds()).isEqualTo(expected);
	}

	@ParameterizedTest(name = "{1} seconds with a limit of {0} hours")
	@CsvSource({ "1, 3601, 3600", "1, 86400, 3600", "24, 9223372036854775807, 86400",
			"2147483647, 7730941129201, 7730941129200" })
	void appliedGivesTheLimitInSecondsWhenTheLongestRunTimeOfTheWorkflowIsAboveIt(int maxDurationHours, long choice,
			long expected) {
		AppliedSettings applied = service.applied(withMaxDuration(choice),
				new AdminSettings(null, maxDurationHours, 30));

		assertThat(applied.maxDurationSeconds()).isEqualTo(expected);
	}

	@ParameterizedTest
	@EnumSource
	void appliedGivesTheChoiceWhenTheWorkflowHasASecondStart(SecondStart choice) {
		AppliedSettings applied = service.applied(new WorkflowSettings(null, null, choice, null),
				NEW_INSTALLATION);

		assertThat(applied.secondStart()).isEqualTo(choice);
	}

	@ParameterizedTest(name = "a limit of {0}")
	@CsvSource({ "30, 7", "7, 7", "6, 6", "1, 1" })
	void appliedGivesTheDefaultNumberOfDaysUpToTheLimitWhenTheWorkflowHasNone(int keepDays, int expected) {
		AppliedSettings applied = service.applied(WorkflowSettings.NO_CHOICE, new AdminSettings(null, 24, keepDays));

		assertThat(applied.keepLogDataDays()).isEqualTo(expected);
	}

	/** 0 is a choice: core then keeps the data only for the newest runs with an error and the newest test runs. */
	@ParameterizedTest(name = "a limit of {0}, the choice {1}")
	@CsvSource({ "30, 14, 14", "30, 30, 30", "30, 31, 30", "5, 7, 5", "30, 0, 0", "1, 0, 0",
			"2147483647, 2147483647, 2147483647" })
	void appliedGivesTheNumberOfDaysOfTheWorkflowUpToTheLimitWhenTheWorkflowHasOne(int keepDays, int choice,
			int expected) {
		AppliedSettings applied = service.applied(new WorkflowSettings(null, null, null, choice),
				new AdminSettings(null, 24, keepDays));

		assertThat(applied.keepLogDataDays()).isEqualTo(expected);
	}

	@Test
	void adminSettingsGivesTheValueOfEachAdminSettingWhenTheTenantHasATimeZone() {
		AppliedSettingsService changed = new AppliedSettingsService(
				new StoredAdminSettings(Map.of("workflows.time-zone", "Asia/Tashkent", "runs.max-duration-hours", 48,
						"runs.keep-days", 25)),
				HOST);

		assertThat(changed.adminSettings()).isEqualTo(new AdminSettings("Asia/Tashkent", 48, 25));
	}

	@Test
	void adminSettingsGivesNoTimeZoneWhenTheTenantHasNone() {
		assertThat(service.adminSettings()).isEqualTo(new AdminSettings(null, 24, 30));
	}

	private static WorkflowSettings withTimeZone(String timeZone) {
		return new WorkflowSettings(timeZone, null, null, null);
	}

	private static WorkflowSettings withMaxDuration(long seconds) {
		return new WorkflowSettings(null, seconds, null, null);
	}

	/**
	 * The 3 admin settings, each with the value of the test or with its default, as the settings service gives them. It
	 * refuses another setting key, and a setting key of another type.
	 */
	private static final class StoredAdminSettings implements SettingReader {

		private final Map<String, Object> values;

		/** @param values the stored value of each setting key that has one */
		StoredAdminSettings(Map<String, Object> values) {
			this.values = Map.copyOf(values);
		}

		@Override
		public List<Map<String, Object>> items(String key) {
			throw new IllegalArgumentException("No list setting in this test: " + key);
		}

		@Override
		public int integer(String key) {
			return switch (key) {
				case "runs.max-duration-hours" -> (Integer) values.getOrDefault(key, 24);
				case "runs.keep-days" -> (Integer) values.getOrDefault(key, 30);
				default -> throw new IllegalArgumentException("No integer setting in this test: " + key);
			};
		}

		@Override
		public Optional<Integer> optionalInteger(String key) {
			throw new IllegalArgumentException("No setting without a default in this test: " + key);
		}

		@Override
		public boolean truthValue(String key) {
			throw new IllegalArgumentException("No setting with a truth value in this test: " + key);
		}

		@Override
		public Optional<String> text(String key) {
			if (!"workflows.time-zone".equals(key)) {
				throw new IllegalArgumentException("No text setting in this test: " + key);
			}
			return Optional.ofNullable((String) values.get(key));
		}

		@Override
		public Optional<String> host(String key) {
			throw new IllegalArgumentException("No host setting in this test: " + key);
		}

		@Override
		public Optional<SecretReference> secretReference(String key) {
			throw new IllegalArgumentException("No secret setting in this test: " + key);
		}

	}

}
