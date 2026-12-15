package io.opencelium.core.invoker.items;

import org.springframework.modulith.NamedInterface;

/** The access of an item of the config of an invoker. */
@NamedInterface(name = "connectors", propagate = false)
public enum ItemAccess {

	/** The connector gives a value, and each OpenCelium user with access to the connector sees it. */
	PUBLIC,

	/** The connector gives a value, and the secret storage keeps it. */
	PROTECTED,

	/** The text of the item in the invoker gives the rule for its value; the connector gives none. */
	PRIVATE

}
