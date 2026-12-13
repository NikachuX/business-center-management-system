import config.Database;
import service.RentalOffice;
import ui.ConsoleMenu;

import java.io.EOFException;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;

public final class Main {
    private Main() {}

    public static void main(String[] args) {
        if (System.console() == null) {
            System.setOut(new PrintStream(System.out, true, StandardCharsets.UTF_8));
            System.setErr(new PrintStream(System.err, true, StandardCharsets.UTF_8));
        }
        try (Connection connection = Database.connect()) {
            new ConsoleMenu(new RentalOffice(connection, Clock.systemDefaultZone())).run();
        } catch (EOFException ignored) {
            System.out.println();
        } catch (SQLException e) {
            System.err.println("Ошибка: " + ConsoleMenu.message(e));
            System.exit(1);
        } catch (IllegalArgumentException | IOException e) {
            System.err.println("Ошибка: " + e.getMessage());
            System.exit(1);
        }
    }
}
