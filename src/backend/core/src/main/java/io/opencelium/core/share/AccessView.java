package io.opencelium.core.share;

import java.util.List;

import io.opencelium.common.acl.AccessLevel;

/** @param owner {@code null} when no OpenCelium user of the tenant has the ID of the owner */
public record AccessView(String owner, List<Entry> entries) {

	public AccessView {
		entries = List.copyOf(entries);
	}

	/** Without a username: a log line can show this text, and a username can be an email. */
	@Override
	public String toString() {
		return "AccessView[entries=" + entries.size() + "]";
	}

	public record Entry(String user, boolean everyone, AccessLevel level) {

		public Entry {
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
