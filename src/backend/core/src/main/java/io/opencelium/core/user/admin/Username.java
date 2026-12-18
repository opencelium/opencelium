package io.opencelium.core.user.admin;

/**
 * The username of an OpenCelium user that an admin makes. It follows the username rules: 1 to 100 characters, where a
 * character is a Unicode code point, and no whitespace and no control character. A no-break space counts as
 * whitespace. Each other character is permitted, for example a letter outside ASCII or the characters of an email. The
 * constructor throws a {@link NullPointerException} for {@code null} and an {@link InvalidUsernameException} with the
 * broken rule for a value that breaks a username rule; the message does not repeat the value.
 *
 * @param value the username
 */
record Username(String value) {

}
