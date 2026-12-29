package io.opencelium.core.secrets.keys;

import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "root-key", propagate = false)
public enum StoredDataKeys {

	NONE,

	NO_MASTER_KEY,

	READABLE,

	OTHER_MASTER_KEY,

	DAMAGED

}
