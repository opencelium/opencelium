package io.opencelium.core.icon;

/** What a request does with the icon of its subject. The access rule of a kind can differ for each operation. */
public enum IconOperation {

	/** The read of the icon. */
	READ,

	/** The set or the removal of the icon. */
	CHANGE

}
