package io.opencelium.core.user.directory;

/**
 * 1 item of the short user list: the user ID, the username and the icon fingerprint of 1 OpenCelium user, and nothing
 * else of the user.
 *
 * @param id       the user ID
 * @param username the username
 * @param icon     the fingerprint of the icon of the OpenCelium user, or {@code null} without an icon
 */
record ShortUser(String id, String username, String icon) {

}
