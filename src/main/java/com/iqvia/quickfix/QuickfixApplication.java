package com.iqvia.quickfix;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import org.springframework.boot.CommandLineRunner;
import org.springframework.context.annotation.Bean;

import javax.sql.DataSource;
import java.sql.Connection;

@SpringBootApplication
public class QuickfixApplication {

	public static void main(String[] args) {
		SpringApplication.run(QuickfixApplication.class, args);
	}

    @Bean
    CommandLineRunner printDatabaseConnection(DataSource dataSource) {
        return args -> {
            try (Connection connection = dataSource.getConnection()) {

                System.out.println("======== DATABASE INFO ========");

                try (var statement = connection.createStatement()) {

                    var info = statement.executeQuery("""
                    SELECT
                        pg_backend_pid(),
                        current_database(),
                        current_schema(),
                        inet_server_addr(),
                        inet_server_port()
                    """);

                    if (info.next()) {
                        System.out.println("Backend PID: " + info.getInt(1));
                        System.out.println("Database: " + info.getString(2));
                        System.out.println("Schema: " + info.getString(3));
                        System.out.println("Server address: " + info.getString(4));
                        System.out.println("Server port: " + info.getInt(5));
                    }

                    System.out.println("======== TABLES ========");

                    var tables = statement.executeQuery("""
                    SELECT tablename
                    FROM pg_tables
                    WHERE schemaname = 'public'
                    ORDER BY tablename
                    """);

                    while (tables.next()) {
                        System.out.println(tables.getString("tablename"));
                    }

                    System.out.println("======== ATTACHMENT COLUMNS ========");

                    var columns = statement.executeQuery("""
                    SELECT
                        column_name,
                        data_type,
                        udt_name,
                        is_nullable
                    FROM information_schema.columns
                    WHERE table_schema = 'public'
                      AND table_name = 'attachment'
                    ORDER BY ordinal_position
                    """);

                    while (columns.next()) {
                        System.out.println(
                                columns.getString("column_name")
                                        + " | "
                                        + columns.getString("data_type")
                                        + " | "
                                        + columns.getString("udt_name")
                                        + " | nullable: "
                                        + columns.getString("is_nullable")
                        );
                    }

                }

                System.out.println("===============================");



            }
        };
    }

}
