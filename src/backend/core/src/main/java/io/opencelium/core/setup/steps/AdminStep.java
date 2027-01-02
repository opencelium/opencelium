package io.opencelium.core.setup.steps;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Predicate;

import com.mongodb.MongoException;

import io.opencelium.common.tenant.TenantId;
import io.opencelium.core.config.mongo.MongoConnection;
import io.opencelium.core.user.store.AdminLookup;
import io.opencelium.startup.setup.exit.SetupFailedException;
import io.opencelium.startup.setup.prompt.Prompter;
import io.opencelium.startup.setup.steps.SetupStep;
import io.opencelium.startup.setup.values.SetupValue;

public final class AdminStep implements SetupStep<SetupContext> {

	private static final String HELP = "The username of the first admin. The admin password is "
			+ SetupContext.FIRST_ADMIN_PASSWORD + ": log in with it at " + SetupContext.LOGIN_PAGE
			+ " after the start, then change it in the browser. The setup asks no admin password.";

	private static final SetupValue<String> ADMIN_USERNAME = SetupValue.of("admin-username", "Admin username", HELP,
			SetupContext.DEFAULT_ADMIN_USERNAME, AdminStep::check, Function.identity());

	private final Predicate<MongoConnection> adminExists;

	public AdminStep() {
		this(connection -> AdminLookup.exists(connection, TenantId.SELF_HOST));
	}

	public AdminStep(Predicate<MongoConnection> adminExists) {
		this.adminExists = Objects.requireNonNull(adminExists, "adminExists");
	}

	@Override
	public String name() {
		return "Admin account";
	}

	@Override
	public List<SetupValue<?>> values() {
		return List.of(ADMIN_USERNAME);
	}

	@Override
	public boolean applicable(SetupContext context) {
		MongoConnection connection = context.mongoConnection();
		try {
			return !adminExists.test(connection);
		}
		catch (MongoException ex) {
			// Not the driver's message: it can quote the connection string.
			throw SetupFailedException.failure("Cannot read MongoDB at " + connection.redacted() + ": "
					+ ex.getClass().getSimpleName() + ". The admin step must know whether an admin exists. Start"
					+ " MongoDB or correct the URI, then run the setup again.");
		}
	}

	@Override
	public void run(SetupContext context, Prompter prompter) {
		String username = context.ask(ADMIN_USERNAME, prompter);
		context.setAdminUsername(username);
		context.filePlan().add(new AdminMarker(context.mongoConnection(), username));
	}

	/** The log of the start shows the username as it is, and a control character could steer the terminal. */
	static Optional<String> check(String value) {
		return value.codePoints().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c))
				? Optional.of("An admin username has no spaces and no control characters.") : Optional.empty();
	}

}
