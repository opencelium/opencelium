package io.opencelium.core.auth.ldap;

import java.util.List;

sealed interface GroupSearchResult {

	record Groups(List<String> dns) implements GroupSearchResult {

		public Groups {
			dns = List.copyOf(dns);
		}

		/** Without the DNs: they show the groups of a person. */
		@Override
		public String toString() {
			return "Groups[count=" + dns.size() + "]";
		}

	}

	record Refused() implements GroupSearchResult {

	}

	record NoServer() implements GroupSearchResult {

	}

}
