package io.opencelium.core.user.directory;

/** Each user of the tenant reads the list, so each field here is open to all of them. */
record ShortUser(String id, String username, String icon) {

}
