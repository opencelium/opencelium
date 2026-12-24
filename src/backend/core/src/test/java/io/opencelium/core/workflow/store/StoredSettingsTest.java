package io.opencelium.core.workflow.store;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The stored form of the settings of a workflow. A damaged document can have a result of a second start that core does
 * not know. The exception then names no stored value, because an application log line can show its text.
 */
class StoredSettingsTest {

	@Test
	void toSettingsThrowsIllegalStateExceptionWithoutTheStoredValueWhenTheSecondStartIsUnknown() {
		StoredSettings damaged = new StoredSettings("Europe/Berlin", 600L, "marker-value", null);

		assertThatThrownBy(damaged::toSettings).isExactlyInstanceOf(IllegalStateException.class)
			.hasMessageNotContainingAny("marker-value", "Europe/Berlin", "600");
	}

}
