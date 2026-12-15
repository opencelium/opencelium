package io.opencelium.core.connector.store;

import java.util.Optional;

import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.stereotype.Repository;

import io.opencelium.core.authz.ResourceAccess;
import io.opencelium.core.tenant.TenantDocuments;

import static org.springframework.data.mongodb.core.query.Criteria.where;

/**
 * The connectors collection, limited to the connectors of the current tenant: each operation goes through the
 * tenant-document access, so a connector of another tenant looks like a connector that does not exist. The read of 1
 * connector carries the access condition of the access control, so the database returns a connector only for an
 * OpenCelium user with an access level on it, and the content of any other connector never leaves the database.
 */
@Repository
class ConnectorRepository {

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

}
