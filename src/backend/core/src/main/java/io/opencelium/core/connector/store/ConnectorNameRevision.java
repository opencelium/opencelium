package io.opencelium.core.connector.store;

import org.bson.Document;

/**
 * The connector key, the connector name, the name key and the revision number of a stored connector: the fields that
 * the move to a new owner reads, so that the values of the connector stay in the database. The text of the value shows
 * no connector name, because a log line can show it.
 *
 * @param key      the connector key
 * @param name     the connector name
 * @param nameKey  the stored name key, which the unique index of the owner compares
 * @param revision the revision number of the stored connector
 */
record ConnectorNameRevision(String key, String name, String nameKey, long revision) {

	/**
	 * @return the names of the stored fields that {@link #of} reads, without the connector key, which each read gives
	 */
	static String[] fields() {
		return new String[] { ConnectorDocument.NAME, ConnectorDocument.NAME_KEY, ConnectorDocument.REVISION };
	}

	/**
	 * @param fields a document with the fields of {@link #fields()} as the database gives them back, and the connector
	 *               key
	 */
	static ConnectorNameRevision of(Document fields) {
		return new ConnectorNameRevision(fields.getString(ConnectorDocument.ID),
				fields.getString(ConnectorDocument.NAME), fields.getString(ConnectorDocument.NAME_KEY),
				fields.get(ConnectorDocument.REVISION, Number.class).longValue());
	}

	@Override
	public String toString() {
		return "ConnectorNameRevision[key=" + key + ", revision=" + revision + "]";
	}

}
