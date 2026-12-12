package io.opencelium.core.invoker.access;

import java.util.List;

import io.opencelium.common.acl.AccessLevel;

/**
 * The owner and the ACL entries of an invoker as an OpenCelium user sees them: with usernames, and with no user ID. The
 * text of the value shows no username, because a log line can show it and a username can be an email.
 *
 * @param owner   the current username of the owner, or {@code null} when no user of the current tenant has the ID of
 *                the owner
 * @param entries the ACL entries in their stored order
 */
record AccessView(String owner, List<Entry> entries) {

	AccessView {
		entries = List.copyOf(entries);
	}

	@Override
	public String toString() {
		return "AccessView[entries=" + entries.size() + "]";
	}

	/**
	 * An ACL entry for 1 OpenCelium user or for each OpenCelium user of the tenant.
	 *
	 * @param user     the current username of the OpenCelium user; {@code null} for an entry for each OpenCelium user
	 * @param everyone {@code true} for an entry for each OpenCelium user of the tenant
	 * @param level    the access level of the entry
	 */
	record Entry(String user, boolean everyone, AccessLevel level) {

		Entry {
			if (everyone == (user != null)) {
				throw new IllegalArgumentException("An entry names 1 username or each OpenCelium user, not both.");
			}
		}

		static Entry ofUser(String username, AccessLevel level) {
			return new Entry(username, false, level);
		}

		static Entry ofEveryone(AccessLevel level) {
			return new Entry(null, true, level);
		}

		@Override
		public String toString() {
			return "Entry[everyone=" + everyone + ", level=" + level + "]";
		}

	}

}
