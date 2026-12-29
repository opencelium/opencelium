package io.opencelium.core.share;

import java.util.List;

import org.bson.Document;

import io.opencelium.common.acl.AccessRule;
import io.opencelium.core.authz.StoredAclMapping;

public record StoredAcl(AccessRule rule, List<Document> entries) {

	public StoredAcl {
		entries = List.copyOf(entries);
	}

	public static StoredAcl of(Document fields) {
		return new StoredAcl(StoredAclMapping.toRule(fields), StoredAclMapping.storedEntries(fields));
	}

	/** Without a user ID: a log line can show this text. */
	@Override
	public String toString() {
		return "StoredAcl[entries=" + entries.size() + "]";
	}

}
