package io.opencelium.buildrules;

import org.sqlite.SQLiteConfig;

/// Breaks the rule "SQLite and java.sql only in execution.state": a class of the library without a type of java.sql.
class SqliteSample {

	SQLiteConfig config() {
		return new SQLiteConfig();
	}

}
