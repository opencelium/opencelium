package io.opencelium.core.user.admin;

import io.opencelium.core.user.store.ManagedUser;

/**
 * The user data of an OpenCelium user: the user ID, the username, the email, the roles, the lock state, the TOTP state,
 * the login strategy and the icon fingerprint.
 *
 * @param user the data of the user document
 * @param icon the fingerprint of the icon of the OpenCelium user, or {@code null} without an icon
 */
record UserData(ManagedUser user, String icon) {

}
