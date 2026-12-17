package io.opencelium.core.settings;

/**
 * The owner of a runtime setting: the whole installation, or the current tenant. The owner selects where core keeps
 * the value and the secret of the setting, and which permission rule a read and a change of the setting need.
 */
public enum SettingOwner {

	/**
	 * A setting of the whole installation, for example the broker connection. Its value is data of the installation,
	 * and its secret is a secret of the installation.
	 */
	INSTALLATION,

	/**
	 * A setting of 1 tenant, for example the global proxy of the tenant. Its value is a tenant document of the
	 * current tenant, and its secret is a secret of the current tenant.
	 */
	TENANT

}
