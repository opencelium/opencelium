package io.opencelium.core.setup.steps;

import java.util.Objects;
import java.util.Optional;

import org.bson.Document;
import org.bson.conversions.Bson;

import com.mongodb.MongoException;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.ReplaceOptions;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.config.mongo.MongoStartupPing;
import io.opencelium.startup.setup.files.PlannedAction;
import io.opencelium.startup.setup.files.SetupActionException;

public final class AdminMarker implements PlannedAction {

	private static final TenantId TENANT = TenantId.SELF_HOST;

	private final MongoConnection connection;

	private final String adminUsername;

	private boolean written;

	/** The marker that this one took the place of; null when there was none. */
	private Document replaced;

	public AdminMarker(MongoConnection connection, String adminUsername) {
		this.connection = Objects.requireNonNull(connection, "connection");
		this.adminUsername = Objects.requireNonNull(adminUsername, "adminUsername");
	}

	@Override
	public String description() {
		return "Write the admin marker into MongoDB: the start makes the admin '" + adminUsername
				+ "' with the admin password " + SetupContext.FIRST_ADMIN_PASSWORD;
	}

	@Override
	public void run() {
		try (MongoClient client = client()) {
			MongoCollection<Document> markers = markers(client);
			replaced = markers.find(id()).first();
			// Before the write: the database can have applied a write whose answer is an error or is lost.
			written = true;
			markers.replaceOne(id(), new Document(AdminMarkerDocument.ID, TENANT.value())
					.append(AdminMarkerDocument.ADMIN_USERNAME, adminUsername), new ReplaceOptions().upsert(true));
		}
		catch (MongoException ex) {
			// Not the driver's message: it can quote the connection string.
			throw new SetupActionException("Cannot write the admin marker to MongoDB at " + connection.redacted()
					+ ": " + ex.getClass().getSimpleName() + ".");
		}
	}

	@Override
	public Optional<String> undo() {
		if (!written) {
			return Optional.empty();
		}
		try (MongoClient client = client()) {
			MongoCollection<Document> markers = markers(client);
			if (replaced == null) {
				markers.deleteOne(id());
			}
			else {
				markers.replaceOne(id(), replaced);
			}
			written = false;
			return Optional.empty();
		}
		catch (RuntimeException ex) {
			return Optional.of("Cannot remove the admin marker from MongoDB at " + connection.redacted()
					+ "; please check the document '" + TENANT + "' of the collection " + AdminMarkerDocument.COLLECTION
					+ " by hand.");
		}
	}

	private MongoClient client() {
		return MongoClients.create(MongoStartupPing.checkSettings(connection));
	}

	private MongoCollection<Document> markers(MongoClient client) {
		return client.getDatabase(connection.databaseName()).getCollection(AdminMarkerDocument.COLLECTION);
	}

	private static Bson id() {
		return Filters.eq(AdminMarkerDocument.ID, TENANT.value());
	}

}
