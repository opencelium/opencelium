package io.opencelium.core.connector.store;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Repository;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The connectors collection, limited to the connectors of the current tenant: each operation goes through the
 * tenant-document access, so a connector of another tenant looks like a connector that does not exist. The read of 1
 * connector carries the access condition of the access control, so the database returns a connector only for an
 * OpenCelium user with an access level on it, and the content of any other connector never leaves the database. The
 * list carries the list condition of the access control, the connectors that the user owns and the connectors with an
 * ACL entry for the user or for each OpenCelium user, also for the tenant admin. It reads only the fields of a list
 * entry, so that the values of the connectors stay in the database, and the database orders the connectors by name
 * key, which is the order of the connector names, not case-sensitive.
 */
@Repository
class ConnectorRepository {

	/**
	 * The order of the name keys. The name key is in the projection of the list, so the database projects the
	 * documents before it sorts them, and the sort holds only the small fields of a list entry.
	 */
	private static final Sort BY_NAME_KEY = Sort.by(Sort.Order.asc(ConnectorDocument.NAME_KEY));

	private final TenantDocuments documents;

	private final ResourceAccess access;

	ConnectorRepository(TenantDocuments documents, ResourceAccess access) {
		this.documents = documents;
		this.access = access;
	}

	/**
	 * @throws org.springframework.dao.DuplicateKeyException when the owner has a connector with the name key already
	 */
	void insert(ConnectorDocument connector) {
		documents.insert(connector);
	}

	/**
	 * Reads the whole connector, with its owner and its ACL entries, only when the access condition of the user
	 * matches. The caller still examines the access level of the user on the owner and the ACL entries that this read
	 * gives.
	 *
	 * @param userId the ID of the OpenCelium user who reads
	 * @param key    the connector key
	 * @return the connector with the key when the OpenCelium user has an access level on it; nothing for a key that no
	 *         connector of the current tenant has and for a connector without an access level for the user
	 */
	Optional<ConnectorDocument> findWithAccessByKey(String userId, String key) {
		return documents.findOne(ConnectorDocument.class,
				new Criteria().andOperator(where(ConnectorDocument.ID).is(key), access.accessCondition(userId)));
	}

	/**
	 * Reads only the fields of a list entry, with the owner and the ACL entries, of each connector that the list
	 * condition of the user matches: the connectors that the user owns and the connectors with an ACL entry for the
	 * user or for each OpenCelium user, also for the tenant admin. The database orders them by name key, without a
	 * collation, so it compares the name keys by their code points. It does not order connectors with the same name key
	 * of different owners; the caller does.
	 *
	 * @param userId the ID of the OpenCelium user who lists
	 * @return the summary of each matching connector, in the order of the name keys; empty when no connector matches
	 * @throws IllegalStateException when a stored ACL entry of a matching connector is unreadable, as
	 *                               {@link ConnectorAclMapping#toRule} says
	 */
	List<ConnectorSummary> findListedSummariesOrderedByNameKey(String userId) {
		return documents
			.findFields(ConnectorDocument.class, access.listCondition(userId), BY_NAME_KEY, ConnectorSummary.fields())
			.stream()
			.map(ConnectorSummary::of)
			.toList();
	}

}
