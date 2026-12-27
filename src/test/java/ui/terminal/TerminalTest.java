package ui.terminal;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.CleanupMode;
import org.junit.jupiter.api.io.TempDir;

import java.awt.Color;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/** Tests für das Terminal (Windows und Linux), ohne Fenster lauffähig. */
@Timeout(60)
class TerminalTest {

    // Windows gibt Ordner beendeter Prozesse manchmal erst verzögert frei
    @TempDir(cleanup = CleanupMode.ON_SUCCESS)
    Path temp;

    private OutputTty tty;
    private File dir;
    private final StringBuffer out = new StringBuffer();

    @BeforeEach
    void setUp() throws IOException {
        tty = new OutputTty();
        // Leerzeichen im Pfad prüft die Anführungszeichen mit
        dir = Files.createDirectory(temp.resolve("mein projekt")).toFile();
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        tty.close();
        Thread.sleep(200);
    }

    @Test
    void ausgabeUndVerketteteBefehle() throws Exception {
        start("echo erstens && echo zweitens");
        awaitOutput("erstens");
        awaitOutput("zweitens");
    }

    @Test
    void exitCodeWirdWeitergegeben() throws Exception {
        OutputTty.Run run = start("exit 3");
        assertTrue(run.process().waitFor(30, TimeUnit.SECONDS));
        assertEquals(3, run.process().exitValue());
    }

    @Test
    void eingabeErreichtDasProgramm() throws Exception {
        String command = javaProgram("Echo", """
            String zeile = new java.util.Scanner(System.in).nextLine();
            System.out.println("bekommen:" + zeile);
            """);
        OutputTty.Run run = start(command);
        tty.write("Welt\r");
        awaitOutput("bekommen:Welt");
        assertTrue(run.process().waitFor(30, TimeUnit.SECONDS));
        assertEquals(0, run.process().exitValue());
    }

    @Test
    void befehlLaeuftImProjektordner() throws Exception {
        Files.writeString(dir.toPath().resolve("marker.txt"), "inhalt-der-datei");
        start(Pty.WINDOWS ? "type marker.txt" : "cat marker.txt");
        awaitOutput("inhalt-der-datei");
    }

    @Test
    void neuerLaufBeendetDenAlten() throws Exception {
        String command = javaProgram("Warten", "Thread.sleep(60_000);");
        Process alt = start(command).process();
        assertTrue(tty.isRunning());
        start("echo neu");
        assertTrue(alt.waitFor(30, TimeUnit.SECONDS), "alter Prozess läuft noch");
        awaitOutput("neu");
    }

    @Test
    void killBeendetLaufendesProgramm() throws Exception {
        Process p = start(javaProgram("Endlos", "Thread.sleep(60_000);")).process();
        Pty.kill(p);
        assertTrue(p.waitFor(30, TimeUnit.SECONDS));
        assertFalse(tty.isRunning());
    }

    @Test
    void shellNimmtBefehleAnUndBeendetSich() throws Exception {
        ShellTty shell = new ShellTty(Pty.shell(dir, 120, 30));
        try {
            // Die Shell-Ausgabe muss gelesen werden, sonst kann der Prozess blockieren
            Thread reader = new Thread(() -> {
                char[] buf = new char[1024];
                try {
                    int n;
                    while ((n = shell.read(buf, 0, buf.length)) != -1) out.append(buf, 0, n);
                } catch (IOException ignored) {
                    // Ende des PTY
                }
            });
            reader.setDaemon(true);
            reader.start();

            shell.write("echo aus-der-shell\r");
            awaitOutput("aus-der-shell");
            shell.write("exit\r");
            assertTrue(shell.process.waitFor(30, TimeUnit.SECONDS), "Shell reagiert nicht auf exit");
        } finally {
            shell.close();
        }
    }

    @Test
    void meldungenBekommenFarbeUndWindowsZeilenenden() throws IOException {
        tty.print("a\nb", Color.RED);
        assertEquals("\u001b[38;2;255;0;0ma\r\nb\u001b[0m", readChunk());
        tty.print("weiss\r\n", Color.WHITE);
        assertEquals("weiss\r\n", readChunk());
    }

    @Test
    void leerenLoeschtBildschirmUndVerlauf() throws IOException {
        tty.clear();
        assertEquals("\u001b[3J\u001b[2J\u001b[H", readChunk());
    }

    // ---- Hilfsmethoden ----

    private OutputTty.Run start(String command) throws IOException {
        return tty.start(command, dir, out::append);
    }

    /** Legt ein kleines Java-Programm an und liefert den Startbefehl dafür. */
    private String javaProgram(String name, String body) throws IOException {
        Path source = dir.toPath().resolve(name + ".java");
        Files.writeString(source, "public class " + name
            + " { public static void main(String[] args) throws Exception {\n" + body + "\n} }",
            StandardCharsets.UTF_8);
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        return "\"" + java + "\" \"" + source + "\"";
    }

    private String readChunk() throws IOException {
        char[] buf = new char[256];
        return new String(buf, 0, tty.read(buf, 0, buf.length));
    }

    private void awaitOutput(String expected) throws InterruptedException {
        long end = System.currentTimeMillis() + 30_000;
        while (!out.toString().contains(expected)) {
            if (System.currentTimeMillis() > end) fail("'" + expected + "' fehlt in der Ausgabe: " + out);
            Thread.sleep(20);
        }
    }
<<<<<<< HEAD
}
=======
}
>>>>>>> branch 'master' of https://github.com/Thillager/TIDE.git
