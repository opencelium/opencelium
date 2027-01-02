package io.opencelium.startup.testsupport.fixture;

import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import io.opencelium.startup.setup.values.EnvironmentSnapshot;
import io.opencelium.startup.setup.values.SetupNames;
import io.opencelium.startup.setup.values.SetupValues;
import io.opencelium.startup.setup.values.ValueSource;

/// The places where a setup of a test takes its values from. No value comes from the environment of the developer.
public final class ValueSources {

	public static final SetupNames NAMES = new SetupNames("OpenCelium", "oc-app.jar", Optional.of("1.2.3"));

	private ValueSources() {
	}

	/// The user types each value.
	public static ValueSource typed() {
		return environment(Map.of());
	}

	public static ValueSource environment(Map<String, String> variables) {
		return new ValueSource(NAMES, SetupValues.NONE, Optional.empty(), false, new EnvironmentSnapshot(variables));
	}

	public static ValueSource file(Path file, Map<String, String> values, boolean batch) {
		return file(file, values, batch, Map.of());
	}

	public static ValueSource file(Path file, Map<String, String> values, boolean batch,
			Map<String, String> variables) {
		return new ValueSource(NAMES, new SetupValues(values), Optional.of(file), batch,
				new EnvironmentSnapshot(variables));
	}

}
