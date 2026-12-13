package config;

import io.github.cdimascio.dotenv.Dotenv;
import io.github.cdimascio.dotenv.DotenvException;
import org.postgresql.ds.PGSimpleDataSource;

import java.sql.Connection;
import java.sql.SQLException;

public final class Database {
    private Database() {}

    public static Connection connect() throws SQLException {
        Dotenv env;
        try {
            env = Dotenv.configure().ignoreIfMissing().load();
        } catch (DotenvException e) {
            throw new IllegalArgumentException("Проверьте формат файла .env в папке src/java");
        }
        int port;
        try {
            port = Integer.parseInt(env.get("DB_PORT", "5432"));
            if (port < 1 || port > 65535) {
                throw new NumberFormatException();
            }
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("DB_PORT должен быть целым числом от 1 до 65535");
        }
        String password = env.get("DB_PASSWORD");
        if (password == null || password.isBlank()) {
            throw new IllegalArgumentException("Укажите DB_PASSWORD в src/java/.env или переменных окружения");
        }
        PGSimpleDataSource source = new PGSimpleDataSource();
        source.setServerNames(new String[]{env.get("DB_HOST", "localhost")});
        source.setPortNumbers(new int[]{port});
        source.setDatabaseName(env.get("DB_NAME", "business_center"));
        source.setUser(env.get("DB_USER", "postgres"));
        source.setPassword(password);
        source.setCurrentSchema("public");
        source.setConnectTimeout(5);
        return source.getConnection();
    }
}
