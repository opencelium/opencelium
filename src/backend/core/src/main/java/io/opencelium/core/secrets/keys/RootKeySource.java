package io.opencelium.core.secrets.keys;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "root-key", propagate = false)
public enum RootKeySource {

	ENV("environment variable " + RootKeyResolver.ENV_VARIABLE),

	FILE("the file named by opencelium.master-key-file"),

	DATA_DIR("<data-dir>/" + RootKeyResolver.DATA_DIR_FILE_NAME),

	GENERATED("a key generated at this start");

	private final String description;

	RootKeySource(String description) {
		this.description = description;
	}

	public String description() {
		return description;
	}

}
