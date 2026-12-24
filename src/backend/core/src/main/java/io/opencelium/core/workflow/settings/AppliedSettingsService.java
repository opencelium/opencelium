package io.opencelium.core.workflow.settings;

import java.time.ZoneId;

import io.opencelium.core.settings.SettingReader;
import io.opencelium.core.workflow.shared.AdminSettings;
import io.opencelium.core.workflow.shared.AppliedSettings;
import io.opencelium.core.workflow.shared.WorkflowSettings;

/**
 * Gives the applied settings of a workflow: the settings that its next run uses. A read of a workflow and a run get
 * them from the same calculation, so a run does what the read shows.
 */
public class AppliedSettingsService {

	private final SettingReader settings;

	private final ZoneId hostTimeZone;

	/**
	 * @param settings     the values of the admin settings
	 * @param hostTimeZone the time zone of the host of core: a time zone with a zone name, or only an offset
	 */
	AppliedSettingsService(SettingReader settings, ZoneId hostTimeZone) {
		this.settings = settings;
		this.hostTimeZone = hostTimeZone;
	}

	/**
	 * Reads the admin settings from the database at each call, so a change is visible at the next call.
	 *
	 * @return the time zone of the current tenant and the admin limits of the installation
	 */
	public AdminSettings adminSettings() {
		throw new UnsupportedOperationException("The read of the admin settings has no implementation yet.");
	}

	/**
	 * Calculates the applied settings. It does not examine the choices: a stored zone name can be unknown after a change
	 * to another Java, and a read of the workflow must still give it.
	 *
	 * @param choices the choices of the workflow; a stored one can be above an admin limit that is lower now
	 * @param admin   the values of {@link #adminSettings()}
	 * @return for each setting the choice, the admin limit when the choice or the default is above it, or the default
	 */
	public AppliedSettings applied(WorkflowSettings choices, AdminSettings admin) {
		throw new UnsupportedOperationException("The calculation of the applied settings has no implementation yet.");
	}

}
