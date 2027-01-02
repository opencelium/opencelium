package io.opencelium.startup.setup.values;

import java.nio.file.Path;

public final class DataDirectoryValue {

	private DataDirectoryValue() {
	}

	public static SetupValue<Path> of(String help, Path defaultDir, Path home) {
		throw new UnsupportedOperationException();
	}

}
