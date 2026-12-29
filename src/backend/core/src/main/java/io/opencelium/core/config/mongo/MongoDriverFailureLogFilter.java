package io.opencelium.core.config.mongo;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import com.mongodb.MongoServerException;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.slf4j.helpers.MessageFormatter;

/**
 * The driver logs a failed command with the exception of the server, whose text can quote stored values, for example
 * those of a unique index. The length limit of its log cuts only the documents.
 */
final class MongoDriverFailureLogFilter extends TurboFilter {

	private static final String DRIVER_LOGGERS = "org.mongodb.driver";

	private static final String FQCN = MongoDriverFailureLogFilter.class.getName();

	private static final org.slf4j.Logger log = LoggerFactory.getLogger(MongoDriverFailureLogFilter.class);

	static void install() {
		if (!(LoggerFactory.getILoggerFactory() instanceof LoggerContext context)) {
			log.warn("The logging is not Logback: at DEBUG, the log of the MongoDB driver can hold stored values from"
					+ " the error text of the server");
			return;
		}
		synchronized (context) {
			if (context.getTurboFilterList().stream().noneMatch(MongoDriverFailureLogFilter.class::isInstance)) {
				var filter = new MongoDriverFailureLogFilter();
				filter.setContext(context);
				filter.start();
				context.addTurboFilter(filter);
			}
		}
	}

	@Override
	public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] params,
			Throwable t) {
		MongoServerException failure = serverFailureIn(t);
		if (failure == null || !logger.getName().startsWith(DRIVER_LOGGERS)) {
			return FilterReply.NEUTRAL;
		}
		String line = MessageFormatter.arrayFormat(format, params).getMessage();
		logger.log(marker, FQCN, Level.toLocationAwareLoggerInteger(level), "{} The server error is {} ({}).",
				new Object[] { line, failure.getCode(), failure.getErrorCodeName() }, null);
		return FilterReply.DENY;
	}

	private static MongoServerException serverFailureIn(Throwable t) {
		for (Throwable cause = t; cause != null; cause = cause.getCause()) {
			if (cause instanceof MongoServerException failure) {
				return failure;
			}
		}
		return null;
	}

}
