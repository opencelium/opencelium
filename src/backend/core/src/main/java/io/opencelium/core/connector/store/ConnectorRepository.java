package io.opencelium.core.connector.store;

import org.springframework.stereotype.Repository;

import io.opencelium.core.tenant.TenantDocuments;

/** The connectors collection, limited to the connectors of the current tenant. */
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
		throw new UnsupportedOperationException("Not implemented yet.");
	}

}
