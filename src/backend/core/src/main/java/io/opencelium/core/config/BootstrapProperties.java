package io.opencelium.core.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.mongodb.autoconfigure.MongoProperties;

import io.opencelium.execution.host.BootstrapPropertyException;

public final class BootstrapProperties {

	public static final String SERVER_PORT = "server.port";

	public static final String LOG_CORRELATION_PATTERN = "logging.pattern.correlation";

	public static final String MONGODB_URI = "spring.mongodb.uri";

	public static final String MONGODB_HOST = "spring.mongodb.host";

	public static final String MONGODB_PORT = "spring.mongodb.port";

	public static final String MONGODB_ADDITIONAL_HOSTS = "spring.mongodb.additional-hosts";

	public static final String MONGODB_USERNAME = "spring.mongodb.username";

	public static final String MONGODB_PASSWORD = "spring.mongodb.password";

	public static final String MONGODB_AUTHENTICATION_DATABASE = "spring.mongodb.authentication-database";

	public static final String MONGODB_DATABASE = "spring.mongodb.database";

	private static final int HIGHEST_PORT = 65535;

	private BootstrapProperties() {
	}

	public static Optional<String> read(Binder binder, String name) {
		return binder.bind(name, String.class).map(Optional::of).orElseGet(Optional::empty);
	}

	/** The error shows no value and has no cause: a value can be a password or a whole URI in the wrong property. */
	public static MongoProperties bindMongo(Binder binder, MongoProperties mongo) {
		try {
			binder.bind("spring.mongodb", Bindable.ofInstance(mongo));
		}
		catch (BindException ex) {
			String property = ex.getName().toString();
			throw property.equals(MONGODB_PORT) ? wrongPort()
					: wrongValue(property, property + " does not have a valid value.");
		}
		if (mongo.getPort() != null && (mongo.getPort() < 1 || mongo.getPort() > HIGHEST_PORT)) {
			throw wrongPort();
		}
		return mongo;
	}

	private static BootstrapPropertyException wrongPort() {
		return wrongValue(MONGODB_PORT, MONGODB_PORT + " is not a number from 1 to " + HIGHEST_PORT + ".");
	}

	private static BootstrapPropertyException wrongValue(String property, String message) {
		return new BootstrapPropertyException(property, message, "Correct the value of " + property + ", or remove it.",
				null);
	}

	/** Boot ignores these properties without a warning when a URI is set. */
	public static List<String> mongoAddressPropertiesSet(MongoProperties mongo) {
		List<String> set = new ArrayList<>();
		addIf(set, mongo.getHost() != null, MONGODB_HOST);
		addIf(set, mongo.getPort() != null, MONGODB_PORT);
		addIf(set, !"mongodb".equals(mongo.getProtocol()), "spring.mongodb.protocol");
		addIf(set, mongo.getUsername() != null, MONGODB_USERNAME);
		addIf(set, mongo.getPassword() != null, MONGODB_PASSWORD);
		addIf(set, mongo.getAuthenticationDatabase() != null, MONGODB_AUTHENTICATION_DATABASE);
		addIf(set, mongo.getReplicaSetName() != null, "spring.mongodb.replica-set-name");
		addIf(set, mongo.getAdditionalHosts() != null && !mongo.getAdditionalHosts().isEmpty(),
				MONGODB_ADDITIONAL_HOSTS);
		return set;
	}

	private static void addIf(List<String> names, boolean condition, String name) {
		if (condition) {
			names.add(name);
		}
	}

}
