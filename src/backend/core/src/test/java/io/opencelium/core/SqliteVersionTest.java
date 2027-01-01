package io.opencelium.core;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/// The dependency management of Spring Boot has an older version of SQLite, with published vulnerabilities, and it changes the
/// version that the module `execution` names. So this test reads the version that is in the application.
class SqliteVersionTest {

	@Test
	void sqliteHasOurVersionWhenTheApplicationUsesIt() throws SQLException {
		try (Connection connection = DriverManager.getConnection("jdbc:sqlite::memory:");
				Statement statement = connection.createStatement();
				ResultSet version = statement.executeQuery("select sqlite_version()")) {
			assertThat(version.next()).isTrue();
			assertThat(version.getString(1)).isEqualTo("3.55.0");
		}
	}

}
