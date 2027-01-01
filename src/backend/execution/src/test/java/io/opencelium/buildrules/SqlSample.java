package io.opencelium.buildrules;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/// Breaks the rule "SQLite and java.sql only in execution.state": a second user of the working file.
class SqlSample {

	Connection open(String file) throws SQLException {
		return DriverManager.getConnection("jdbc:sqlite:" + file);
	}

}
