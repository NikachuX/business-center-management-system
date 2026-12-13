package repository;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

public final class Jdbc {
    @FunctionalInterface
    public interface Work<T> {
        T run() throws SQLException;
    }

    @FunctionalInterface
    interface Mapper<T> {
        T read(ResultSet row) throws SQLException;
    }

    private final Connection connection;

    public Jdbc(Connection connection) {
        this.connection = connection;
    }

    public <T> T transaction(Work<T> work) throws SQLException {
        if (!connection.getAutoCommit()) {
            return work.run();
        }
        connection.setAutoCommit(false);
        try {
            T result = work.run();
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException error) {
            try {
                connection.rollback();
            } catch (SQLException rollbackError) {
                error.addSuppressed(rollbackError);
                connection.close();
            }
            throw error;
        } finally {
            if (!connection.isClosed()) {
                connection.setAutoCommit(true);
            }
        }
    }

    private void bind(PreparedStatement statement, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            statement.setObject(i + 1, args[i]);
        }
    }

    <T> List<T> query(String sql, Mapper<T> mapper, Object... args) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, args);
            try (ResultSet rows = statement.executeQuery()) {
                List<T> result = new ArrayList<>();
                while (rows.next()) {
                    result.add(mapper.read(rows));
                }
                return result;
            }
        }
    }

    <T> T one(String sql, Mapper<T> mapper, String missing, Object... args) throws SQLException {
        List<T> result = query(sql, mapper, args);
        if (result.isEmpty()) {
            throw new IllegalArgumentException(missing);
        }
        return result.getFirst();
    }

    long insert(String sql, Object... args) throws SQLException {
        return one(sql, row -> row.getLong(1), "Не удалось получить идентификатор", args);
    }

    int update(String sql, Object... args) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, args);
            return statement.executeUpdate();
        }
    }
}
