package io.opencelium.core.connector.store;

import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;

/**
 * The connectors collection, limited to the connectors of the current tenant: each operation goes through the
 * tenant-document access, so a connector of another tenant looks like a connector that does not exist.
 */
@Repository
class ConnectorRepository {

	private final TenantDocuments documents;

	ConnectorRepository(TenantDocuments documents) {
		this.documents = documents;
	}

	/**
	 * @throws org.springframework.dao.DuplicateKeyException when the owner has a connector with the name key already
	 */
	void insert(ConnectorDocument connector) {
		documents.insert(connector);
	}

}
